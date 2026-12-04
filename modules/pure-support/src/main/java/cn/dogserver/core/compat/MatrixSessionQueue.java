package cn.dogserver.core.compat;

import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;

public final class MatrixSessionQueue<P> implements AutoCloseable {
    private final Scheduler scheduler;
    private final Function<P, UUID> key;
    private final Predicate<P> current;
    private final Action<P> action;
    private final Predicate<Throwable> retryable;
    private final Consumer<Throwable> failure;
    private final Map<UUID, Job> jobs = new HashMap<UUID, Job>();
    private final long[] delays = new long[]{5L, 20L, 40L, 80L};
    private boolean closed;

    public MatrixSessionQueue(Scheduler scheduler, Function<P, UUID> key, Predicate<P> current, Action<P> action, Predicate<Throwable> retryable, Consumer<Throwable> failure) {
        this.scheduler = scheduler;
        this.key = key;
        this.current = current;
        this.action = action;
        this.retryable = retryable;
        this.failure = failure;
    }

    public void request(P player, long delay) {
        UUID id = this.key.apply(player);
        this.cancel(id);
        if (this.closed || !this.current.test(player)) {
            return;
        }
        Job job = new Job(player);
        this.jobs.put(id, job);
        job.ticket = this.scheduler.later(() -> this.attempt(id, job), delay);
    }

    private void attempt(UUID id, Job job) {
        if (this.closed || this.jobs.get(id) != job) {
            return;
        }
        job.ticket = null;
        if (!this.current.test(job.player)) {
            this.jobs.remove(id, job);
            return;
        }
        try {
            this.action.run(job.player);
            this.jobs.remove(id, job);
        } catch (LinkageError | ReflectiveOperationException | RuntimeException throwable) {
            if (!this.current.test(job.player)) {
                this.jobs.remove(id, job);
                return;
            }
            if (this.retryable.test(throwable) && job.retries < this.delays.length) {
                job.ticket = this.scheduler.later(() -> this.attempt(id, job), this.delays[job.retries++]);
                return;
            }
            this.jobs.remove(id, job);
            this.failure.accept(throwable);
        }
    }

    public void cancel(UUID id) {
        Job job = this.jobs.remove(id);
        if (job != null && job.ticket != null) {
            job.ticket.cancel();
        }
    }

    public int size() {
        return this.jobs.size();
    }

    @Override
    public void close() {
        this.closed = true;
        for (UUID id : List.copyOf(this.jobs.keySet())) {
            this.cancel(id);
        }
    }

    public static Throwable root(Throwable throwable) {
        Set<Throwable> seen = Collections.newSetFromMap(new IdentityHashMap<Throwable, Boolean>());
        while (throwable.getCause() != null && seen.add(throwable.getCause())) {
            throwable = throwable.getCause();
        }
        return throwable;
    }

    public static boolean playerNotReady(Throwable throwable) {
        Throwable cause = MatrixSessionQueue.root(throwable);
        if (cause instanceof NullPointerException) {
            return true;
        }
        return cause instanceof RuntimeException && String.valueOf(cause.getMessage()).contains("has not been initialized");
    }

    public static interface Scheduler {
        public Ticket later(Runnable runnable, long delay);
    }

    public static interface Action<P> {
        public void run(P player) throws ReflectiveOperationException;
    }

    private final class Job {
        final P player;
        int retries;
        Ticket ticket;

        Job(P player) {
            this.player = player;
        }
    }

    public static interface Ticket {
        public void cancel();
    }
}