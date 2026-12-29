package cn.dogserver.core;

import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.logging.Level;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitTask;

/** 轻量调度器。构造和登记不启动心跳，所有方法只在 Paper 主线程调用。 */
public final class CoreKernel implements AutoCloseable {
    private static final long GRID_TICKS = 20L;

    public enum Slot {
        T0(0), T5(5), T10(10), T15(15);

        final int offset;
        Slot(int offset) { this.offset = offset; }
    }

    public interface Cancellation {
        void cancel();
    }

    private record Key(String owner, String name) {}

    private static final class Job {
        final Key key;
        final Runnable action;
        final long period;
        final long order;
        final int gridOffset;
        long next;
        boolean failing;
        long lastGridError;
        long gridErrors;

        Job(Key key, Runnable action, long period, long next, long order, int gridOffset) {
            this.key = key;
            this.action = action;
            this.period = period;
            this.next = next;
            this.order = order;
            this.gridOffset = gridOffset;
        }
    }

    private final Plugin plugin;
    private final Map<Key, Job> jobs = new LinkedHashMap<>();
    private BukkitTask heartbeat;
    private Job[] schedule = {};
    private long tick;
    private long nextOrder;
    private long gridOrder = Long.MAX_VALUE;
    private int lastPaperTick;

    public CoreKernel(Plugin plugin) {
        this.plugin = plugin;
    }

    /** 启动唯一的主线程心跳；已经运行时不重复启动。 */
    public void start() {
        if (heartbeat == null) {
            // 原整秒任务排在启动时的普通任务之后、后续登记的普通任务之前。
            gridOrder = nextOrder++;
            rebuild();
            lastPaperTick = plugin.getServer().getCurrentTick();
            heartbeat = plugin.getServer().getScheduler().runTaskTimer(plugin, this::step, 1L, 1L);
        }
    }

    /** 准点任务：等待 delayTicks 后首跑（0 表示下一 tick），随后严格按 periodTicks 执行。 */
    public Cancellation exact(String owner, String name, long delayTicks, long periodTicks, Runnable action) {
        if (delayTicks < 0 || periodTicks < 1) throw new IllegalArgumentException("delay >= 0, period >= 1");
        return put(owner, name, now() + Math.max(1L, delayTicks), periodTicks, -1, action);
    }

    /** 错峰任务：周期单位为 20 tick。先等一个周期，再对齐选定槽；此后周期不变。 */
    public Cancellation phased(String owner, String name, Slot slot, int frames, Runnable action) {
        if (frames < 1) throw new IllegalArgumentException("frames >= 1");
        long period = frames * GRID_TICKS;
        long first = now() + period;
        first += Math.floorMod(slot.offset - first, GRID_TICKS);
        return put(owner, name, first, period, -1, action);
    }

    /** 沿用原整秒节拍：周期向上取整到 20 tick，从上个整秒算首次时间。 */
    public Cancellation onSecondGrid(String owner, String name, long requestedTicks, Runnable action) {
        return onSecondGrid(owner, name, Slot.T0, requestedTicks, action);
    }

    /** 周期保持原样，只把首跑及后续回调移到本秒的指定槽位。 */
    public Cancellation onSecondGrid(String owner, String name, Slot slot, long requestedTicks, Runnable action) {
        long period = Math.max(GRID_TICKS, (requestedTicks + GRID_TICKS - 1L) / GRID_TICKS * GRID_TICKS);
        // 心跳前的 Bukkit 回调仍应看到上一跳，不能提前跨到本秒。
        long first = tick - Math.floorMod(tick, GRID_TICKS) + period + slot.offset;
        return put(owner, name, first, period, slot.offset, action);
    }

    // 同模块同名任务直接替换；不同模块互不影响。
    private Cancellation put(String owner, String name, long first, long period, int gridOffset, Runnable action) {
        Key key = new Key(owner, name);
        Job previous = jobs.get(key);
        long order = previous == null ? nextOrder++ : previous.order;
        Job job = new Job(key, action, period, first, order, gridOffset);
        jobs.put(key, job);
        rebuild();
        // 句柄只取消这一次登记，不会误删同名的新任务。
        return () -> {
            if (jobs.remove(key, job)) rebuild();
        };
    }

    public void cancel(String owner, String name) {
        if (jobs.remove(new Key(owner, name)) != null) rebuild();
    }

    public void cancelOwner(String owner) {
        if (jobs.keySet().removeIf(key -> key.owner().equals(owner))) rebuild();
    }

    private void rebuild() {
        // 任务列表只在注册和取消时复制，不在每个 tick 分配新数组。
        schedule = jobs.values().toArray(Job[]::new);
        Arrays.sort(schedule, Comparator.comparingLong(job -> job.gridOffset >= 0 ? gridOrder : job.order));
    }

    private long now() {
        // 当本 tick 的事件早于心跳，延迟 1 tick 也不能在同一 tick 提前运行。
        return heartbeat == null ? tick : tick + (plugin.getServer().getCurrentTick() - lastPaperTick);
    }

    private void step() {
        lastPaperTick = plugin.getServer().getCurrentTick();
        ++tick;
        for (Job job : schedule) {
            if (tick < job.next || (job.gridOffset >= 0 && Math.floorMod(tick, GRID_TICKS) != job.gridOffset)) continue;
            // 排在前面的回调可能刚刚取消或替换了这个任务。
            if (jobs.get(job.key) != job) continue;
            job.next = tick + job.period;
            try {
                job.action.run();
                job.failing = false;
            } catch (Throwable failure) {
                // 各个任务互相隔离，但不吞掉 JVM 致命错误或线程终止。
                if (failure instanceof VirtualMachineError fatal) throw fatal;
                if (failure instanceof ThreadDeath fatal) throw fatal;
                logFailure(job, failure);
            }
        }
    }

    private void logFailure(Job job, Throwable failure) {
        if (job.gridOffset >= 0) {
            ++job.gridErrors;
            long time = System.nanoTime();
            if (job.lastGridError == 0L || time - job.lastGridError >= 300_000_000_000L) {
                plugin.getLogger().warning("[公共周期调度] 任务 " + job.key.name() + " 执行失败（累计 "
                        + job.gridErrors + " 次），其他周期任务不受影响: " + failure.getMessage());
                job.lastGridError = time;
                job.gridErrors = 0;
            }
        } else {
            if (!job.failing) plugin.getLogger().log(Level.WARNING,
                    job.key.owner() + "/" + job.key.name() + " failed", failure);
            job.failing = true;
        }
    }

    /** 停止并清空任务；再次 start 从第 0 tick 开始，不恢复旧任务。 */
    @Override
    public void close() {
        if (heartbeat != null) {
            heartbeat.cancel();
            heartbeat = null;
        }
        jobs.clear();
        rebuild();
        tick = 0;
        nextOrder = 0;
        gridOrder = Long.MAX_VALUE;
    }
}
