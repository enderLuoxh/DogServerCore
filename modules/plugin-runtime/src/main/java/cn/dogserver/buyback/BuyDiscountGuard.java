package cn.dogserver.buyback;

import java.util.HashSet;
import java.util.Iterator;
import java.util.Set;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.inventory.CookingRecipe;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.Recipe;
import org.bukkit.inventory.RecipeChoice;
import org.bukkit.inventory.ShapedRecipe;
import org.bukkit.inventory.ShapelessRecipe;
import org.bukkit.inventory.SmithingRecipe;
import org.bukkit.inventory.SmithingTransformRecipe;
import org.bukkit.inventory.SmithingTrimRecipe;
import org.bukkit.inventory.StonecuttingRecipe;
import org.bukkit.inventory.RecipeChoice.ExactChoice;
import org.bukkit.inventory.RecipeChoice.MaterialChoice;

final class BuyDiscountGuard {
   private BuyDiscountGuard() {
   }

   static Set<String> recipeIngredients() {
      HashSet var0 = new HashSet();
      Iterator var1 = Bukkit.recipeIterator();

      while (var1.hasNext()) {
         Recipe var2 = (Recipe)var1.next();
         if (var2 instanceof ShapedRecipe var3) {
            var3.getChoiceMap().values().forEach(var1x -> add(var0, var1x));
         } else if (var2 instanceof ShapelessRecipe var4) {
            var4.getChoiceList().forEach(var1x -> add(var0, var1x));
         } else if (var2 instanceof CookingRecipe var5) {
            add(var0, var5.getInputChoice());
         } else if (var2 instanceof StonecuttingRecipe var6) {
            add(var0, var6.getInputChoice());
         } else if (var2 instanceof SmithingRecipe var7) {
            add(var0, var7.getBase());
            add(var0, var7.getAddition());
            if (var7 instanceof SmithingTransformRecipe var8) {
               add(var0, var8.getTemplate());
            } else if (var7 instanceof SmithingTrimRecipe var9) {
               add(var0, var9.getTemplate());
            }
         }
      }

      return var0;
   }

   private static void add(Set<String> var0, RecipeChoice var1) {
      if (var1 != null) {
         if (var1 instanceof MaterialChoice var3) {
            for (Material var5 : var3.getChoices()) {
               var0.add(var5.name());
            }
         } else {
            if (!(var1 instanceof ExactChoice var2)) {
               throw new IllegalStateException("Unknown recipe ingredient type: " + var1.getClass().getName());
            }

            for (ItemStack var7 : var2.getChoices()) {
               var0.add(var7.getType().name());
            }
         }
      }
   }
}
