package com.fluxcraft.MiaoMenu.foliacall;

import org.bukkit.entity.Entity;
import org.bukkit.plugin.Plugin;

public interface FoliaAdapter {
   void runTaskLaterForEntity(Plugin var1, Entity var2, Runnable var3, long var4);
}
