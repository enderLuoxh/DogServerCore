package cn.dogserver.core;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;

public abstract class AbstractModule implements CoreModule {
   protected final DogServerCore plugin;
   private boolean enabled;
   private ModuleTaskScope taskScope;
   private final Set<Listener> listeners = Collections.newSetFromMap(new IdentityHashMap<>());

   protected AbstractModule(DogServerCore var1) {
      this.plugin = var1;
   }

   final void prepareTaskScope() {
      if (this.taskScope != null) {
         this.taskScope.close();
      }

      this.taskScope = new ModuleTaskScope(this.plugin, this.id());
   }

   protected final ModuleTaskScope tasks() {
      if (this.taskScope == null) {
         throw new IllegalStateException("模块尚未初始化");
      } else {
         return this.taskScope;
      }
   }

   protected final void register(Listener var1) {
      this.listeners.add(var1);
      this.plugin.getServer().getPluginManager().registerEvents(var1, this.plugin);
   }

   protected final void unregister(Listener var1) {
      HandlerList.unregisterAll(var1);
      this.listeners.remove(var1);
   }

   final void cleanupListeners() {
      this.plugin.kernel().cancelOwner(this.id());
      if (this.taskScope != null) {
         this.taskScope.close();
      }

      for (Listener var2 : this.listeners) {
         HandlerList.unregisterAll(var2);
      }

      this.listeners.clear();
   }

   final void markEnabled(boolean var1) {
      this.enabled = var1;
   }

   public final boolean isEnabled() {
      return this.enabled;
   }
}
