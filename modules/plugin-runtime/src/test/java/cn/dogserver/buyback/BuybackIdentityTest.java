package cn.dogserver.buyback;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataContainer;

/**
 * Offline checks for the defensive identity gate used by shulker buyback.
 *
 * <p>The gate is deliberately independent of item serialization and of the
 * server-side Material enum: a stack may only be treated as a plain vanilla
 * entry when it has no persistent data, display identity, lore, enchantments,
 * attribute modifiers, unbreakable flag or custom model data.</p>
 */
public final class BuybackIdentityTest {
   private static int checks;

   private BuybackIdentityTest() {
   }

   public static void main(String[] args) {
      buybackIdentityPassesPlainVanillaMeta();
      buybackIdentityRejectsEveryCustomMarker();
      System.out.println("BUYBACK_IDENTITY_PASS checks=" + checks);
   }

   private static void buybackIdentityPassesPlainVanillaMeta() {
      check("null meta on a meta-bearing stack", ShulkerBuyback.plainMeta(null), false);
      check("empty vanilla meta", ShulkerBuyback.plainMeta(meta(false, false, false, false, false, false, false, false)), true);
   }

   private static void buybackIdentityRejectsEveryCustomMarker() {
      check("pdc", ShulkerBuyback.plainMeta(meta(true, false, false, false, false, false, false, false)), false);
      check("display name", ShulkerBuyback.plainMeta(meta(false, true, false, false, false, false, false, false)), false);
      check("item name", ShulkerBuyback.plainMeta(meta(false, false, true, false, false, false, false, false)), false);
      check("lore", ShulkerBuyback.plainMeta(meta(false, false, false, true, false, false, false, false)), false);
      check("enchants", ShulkerBuyback.plainMeta(meta(false, false, false, false, true, false, false, false)), false);
      check("attributes", ShulkerBuyback.plainMeta(meta(false, false, false, false, false, true, false, false)), false);
      check("unbreakable", ShulkerBuyback.plainMeta(meta(false, false, false, false, false, false, true, false)), false);
      check("custom model data", ShulkerBuyback.plainMeta(meta(false, false, false, false, false, false, false, true)), false);
      check("all markers",
            ShulkerBuyback.plainMeta(meta(true, true, true, true, true, true, true, true)), false);
   }

   private static void check(String name, boolean actual, boolean expected) {
      checks++;
      if (actual != expected) {
         throw new AssertionError(name + ": expected " + expected + " but got " + actual);
      }
   }

   private static ItemMeta meta(boolean pdc, boolean displayName, boolean itemName, boolean lore,
                                boolean enchants, boolean attributes, boolean unbreakable, boolean customModelData) {
      final PersistentDataContainer container = pdcContainer(pdc);
      InvocationHandler handler = (proxy, method, args) -> {
         switch (method.getName()) {
            case "getPersistentDataContainer":
               return container;
            case "hasDisplayName":
               return displayName;
            case "hasItemName":
               return itemName;
            case "hasLore":
               return lore;
            case "hasEnchants":
               return enchants;
            case "hasAttributeModifiers":
               return attributes;
            case "isUnbreakable":
               return unbreakable;
            case "hasCustomModelData":
               return customModelData;
            case "hashCode":
               return System.identityHashCode(proxy);
            case "equals":
               return proxy == args[0];
            case "toString":
               return "synthetic-item-meta";
            default:
               return defaultValue(method.getReturnType());
         }
      };
      return (ItemMeta) Proxy.newProxyInstance(BuybackIdentityTest.class.getClassLoader(),
            new Class<?>[]{ItemMeta.class}, handler);
   }

   private static PersistentDataContainer pdcContainer(boolean nonEmpty) {
      InvocationHandler handler = (proxy, method, args) -> {
         switch (method.getName()) {
            case "isEmpty":
               return !nonEmpty;
            case "hashCode":
               return Boolean.hashCode(nonEmpty);
            case "equals":
               return proxy == args[0];
            case "toString":
               return "synthetic-pdc";
            default:
               return defaultValue(method.getReturnType());
         }
      };
      return (PersistentDataContainer) Proxy.newProxyInstance(BuybackIdentityTest.class.getClassLoader(),
            new Class<?>[]{PersistentDataContainer.class}, handler);
   }

   private static Object defaultValue(Class<?> type) {
      if (!type.isPrimitive()) {
         return null;
      }
      if (type == boolean.class) {
         return false;
      }
      if (type == char.class) {
         return '\0';
      }
      if (type == byte.class) {
         return (byte) 0;
      }
      if (type == short.class) {
         return (short) 0;
      }
      if (type == int.class) {
         return 0;
      }
      if (type == long.class) {
         return 0L;
      }
      if (type == float.class) {
         return 0F;
      }
      return 0D;
   }
}