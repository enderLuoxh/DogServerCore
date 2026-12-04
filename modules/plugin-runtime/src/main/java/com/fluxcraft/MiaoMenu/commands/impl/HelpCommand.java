package com.fluxcraft.MiaoMenu.commands.impl;

import com.fluxcraft.MiaoMenu.commands.PluginCommand;
import com.fluxcraft.MiaoMenu.utils.Lang;
import java.util.Map;
import java.util.Map.Entry;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.command.CommandSender;

public class HelpCommand implements PluginCommand {
   private final Map<String, String> commandDescriptions;
   private static final LegacyComponentSerializer LEGACY_SERIALIZER = LegacyComponentSerializer.legacyAmpersand();

   public HelpCommand(Map<String, String> var1) {
      this.commandDescriptions = var1;
   }

   @Override
   public void execute(CommandSender var1, String[] var2) {
      String var3 = Lang.get("message.help.header");
      TextComponent var4 = LEGACY_SERIALIZER.deserialize(var3);
      var1.sendMessage(var4);

      for (Entry var6 : this.commandDescriptions.entrySet()) {
         String var7 = (String)var6.getKey();
         String var8 = (String)var6.getValue();
         Component var9 = ((TextComponent)((TextComponent)((TextComponent)Component.text(var7).color(NamedTextColor.YELLOW)).decorate(TextDecoration.BOLD))
               .clickEvent(ClickEvent.suggestCommand("/dgm " + var7)))
            .hoverEvent(Component.text(var8).asHoverEvent());
         TextComponent var10 = LEGACY_SERIALIZER.deserialize(var8);
         var1.sendMessage(
            ((TextComponent)((TextComponent)((TextComponent)Component.empty().append(Component.text(" ☛ ").color(NamedTextColor.DARK_GRAY))).append(var9))
                  .append(Component.text(" : ").color(NamedTextColor.GRAY)))
               .append(var10)
         );
      }

      String var11 = Lang.get("message.help.usage");
      TextComponent var12 = LEGACY_SERIALIZER.deserialize(var11);
      var1.sendMessage(Component.empty());
      var1.sendMessage(var12);
   }
}
