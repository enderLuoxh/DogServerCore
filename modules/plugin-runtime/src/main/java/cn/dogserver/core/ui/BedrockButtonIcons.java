package cn.dogserver.core.ui;

import org.geysermc.cumulus.form.SimpleForm.Builder;
import org.geysermc.cumulus.util.FormImage.Type;

public final class BedrockButtonIcons {
   public static Builder button(Builder var0, String var1) {
      return var0.button(var1, Type.PATH, icon(var1));
   }

   private static String icon(String var0) {
      String var1 = var0.replaceAll("§[0-9a-fk-or]", "");
      if (var1.contains("上一页")) {
         return "textures/ui/arrow_left";
      } else if (var1.contains("下一页")) {
         return "textures/ui/arrow_right";
      } else if (var1.contains("取消") || var1.contains("返回") || var1.contains("暂停") || var1.contains("关闭")) {
         return "textures/blocks/barrier";
      } else if (var1.contains("删除")) {
         return "textures/items/flint_and_steel";
      } else if (var1.contains("点1") || var1.contains("A 点")) {
         return "textures/items/gold_shovel";
      } else if (var1.contains("点2") || var1.contains("B 点")) {
         return "textures/items/iron_shovel";
      } else if (var1.contains("名称")) {
         return "textures/items/name_tag";
      } else if (var1.contains("确认") || var1.contains("预览")) {
         return "textures/items/emerald";
      } else if (var1.contains("2D") || var1.contains("3D")) {
         return "textures/items/door_wood";
      } else {
         return !var1.contains("校准") && !var1.contains("刷新") && !var1.contains("位置") ? "textures/blocks/chest_front" : "textures/items/compass_item";
      }
   }
}
