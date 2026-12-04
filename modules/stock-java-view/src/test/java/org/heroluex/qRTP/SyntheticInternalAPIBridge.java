package org.heroluex.qRTP;

import io.papermc.paper.InternalAPIBridge;
import java.io.IOException;
import java.lang.reflect.Proxy;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.function.Predicate;
import org.bukkit.GameRule;
import org.bukkit.NamespacedKey;
import org.bukkit.Statistic;
import org.bukkit.attribute.Attributable;
import org.bukkit.block.Biome;
import org.bukkit.command.CommandSender;
import org.bukkit.damage.DamageEffect;
import org.bukkit.damage.DamageSource;
import org.bukkit.enchantments.EnchantmentOffer;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Pose;
import org.bukkit.entity.SpawnCategory;
import org.bukkit.inventory.ItemStack;
import io.papermc.paper.persistence.PersistentDataKey;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;
import org.jetbrains.annotations.Nullable;

/**
 * Test-only Paper internal bridge.
 *
 * <p>{@code org.bukkit.block.Biome} statically asks this bridge for its legacy
 * custom-biome singleton. Only {@link #constructLegacyCustomBiome()} is used by
 * the landing fixtures; every other operation dies with
 * {@link UnsupportedOperationException} instead of returning a fabricated value.
 */
public final class SyntheticInternalAPIBridge implements InternalAPIBridge {
    @Override
    public Biome constructLegacyCustomBiome() {
        return (Biome) Proxy.newProxyInstance(SyntheticInternalAPIBridge.class.getClassLoader(),
                new Class<?>[]{Biome.class}, (proxy, method, args) -> switch (method.getName()) {
                    case "getKey" -> NamespacedKey.minecraft("custom");
                    case "translationKey" -> "biome.minecraft.custom";
                    case "toString" -> "custom";
                    case "hashCode" -> "custom".hashCode();
                    case "equals" -> proxy == args[0];
                    default -> null;
                });
    }

    @Override
    public io.papermc.paper.world.damagesource.CombatEntry createCombatEntry(
            LivingEntity entity, DamageSource source, float damage) {
        throw new UnsupportedOperationException();
    }

    @Override
    public io.papermc.paper.world.damagesource.CombatEntry createCombatEntry(
            DamageSource source, float damage,
            io.papermc.paper.world.damagesource.FallLocationType fallLocation, float fallDistance) {
        throw new UnsupportedOperationException();
    }

    @Override
    public Predicate<io.papermc.paper.command.brigadier.CommandSourceStack> restricted(
            Predicate<io.papermc.paper.command.brigadier.CommandSourceStack> predicate, boolean restricted) {
        throw new UnsupportedOperationException();
    }

    @Override
    public io.papermc.paper.datacomponent.item.ResolvableProfile defaultMannequinProfile() {
        throw new UnsupportedOperationException();
    }

    @Override
    public com.destroystokyo.paper.SkinParts.Mutable allSkinParts() {
        throw new UnsupportedOperationException();
    }

    @Override
    public net.kyori.adventure.text.Component defaultMannequinDescription() {
        throw new UnsupportedOperationException();
    }

    @Override
    public <MODERN, LEGACY> GameRule<LEGACY> legacyGameRuleBridge(
            GameRule<MODERN> rule, Function<LEGACY, MODERN> modern, Function<MODERN, LEGACY> legacy,
            Class<LEGACY> legacyType) {
        throw new UnsupportedOperationException();
    }

    @Override
    public Set<Pose> validMannequinPoses() {
        throw new UnsupportedOperationException();
    }

    @Override
    public io.papermc.paper.entity.poi.PoiType.Occupancy createOccupancy(String type) {
        throw new UnsupportedOperationException();
    }

    @Override
    public DamageSource.Builder createDamageSourceBuilder(org.bukkit.damage.DamageType type) {
        throw new UnsupportedOperationException();
    }

    @Override
    public DamageEffect getDamageEffect(String key) {
        throw new UnsupportedOperationException();
    }

    @Override
    public String getTranslationKey(EntityType type) {
        throw new UnsupportedOperationException();
    }

    @Override
    public SpawnCategory getSpawnCategory(EntityType type) {
        throw new UnsupportedOperationException();
    }

    @Override
    public ItemStack deserializeItem(byte[] bytes) {
        throw new UnsupportedOperationException();
    }

    @Override
    public boolean hasDefaultEntityAttributes(NamespacedKey key) {
        return false;
    }

    @Override
    public Attributable getDefaultEntityAttributes(NamespacedKey key) {
        throw new UnsupportedOperationException();
    }

    @Override
    public String getStatisticCriteriaKey(Statistic statistic) {
        throw new UnsupportedOperationException();
    }

    @Override
    public io.papermc.paper.plugin.lifecycle.event.LifecycleEventManager<Plugin> createPluginLifecycleEventManager(
            JavaPlugin plugin, BooleanSupplier dynamic) {
        throw new UnsupportedOperationException();
    }

    @Override
    public ItemStack createEmptyStack() {
        throw new UnsupportedOperationException();
    }

    @Override
    public net.kyori.adventure.text.Component resolveWithContext(
            net.kyori.adventure.text.Component component, CommandSender sender,
            @Nullable Entity source, boolean interpret) throws IOException {
        throw new UnsupportedOperationException();
    }

    @Override
    public net.kyori.adventure.text.flattener.ComponentFlattener componentFlattener() {
        throw new UnsupportedOperationException();
    }

    @Override
    public <C> PersistentDataKey<C> createPersistentDataKey(
            net.kyori.adventure.key.Key key, PersistentDataType<?, C> type) {
        throw new UnsupportedOperationException();
    }

    @Override
    public EnchantmentOffer[] rollEnchantmentOffers(ItemStack stack, int level, int seed, int enchantability) {
        throw new UnsupportedOperationException();
    }
}