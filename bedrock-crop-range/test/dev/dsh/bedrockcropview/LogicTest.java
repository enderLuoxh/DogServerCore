package dev.dsh.bedrockcropview;

import java.util.List;
import java.util.Set;

/**
 * No JUnit: run with `java -cp out/test dev.dsh.bedrockcropview.LogicTest`.
 */
public final class LogicTest {
    private static int passed;
    private static int failed;

    public static void main(String[] args) {
        testCropRules();
        testHysteresis();
        testRangeMath();
        testSettingsValidation();
        System.out.println("LogicTest: " + passed + " passed, " + failed + " failed");
        if (failed != 0) {
            System.exit(1);
        }
    }

    private static void testCropRules() {
        CropRules rules = new CropRules(Set.of(
                "farmersdelight:cabbages",
                "farmersdelight:onions",
                "farmersdelight:tomatoes",
                "farmersdelight:rice",
                "corn_delight:corn_crop",
                "veggiesdelight:broccoli_crop"
        ));
        check("cabbage is crop", rules.isCropBlockId("farmersdelight:cabbages"));
        check("case-insensitive", rules.isCropBlockId("FarmerSdelight:Onions"));
        check("corn add-on is crop", rules.isCropBlockId("corn_delight:corn_crop"));
        check("broccoli add-on is crop", rules.isCropBlockId("veggiesdelight:broccoli_crop"));
        check("excluded bell pepper rejected", !rules.isCropBlockId("veggiesdelight:bellpepper_crop"));
        check("dumplings crop rejected", !rules.isCropBlockId("dumplings_delight:garlic"));
        check("item display id rejected", !rules.isCropBlockId("farmersdelight:entity_renderer/cabbages_stage0"));
        check("null rejected", !rules.isCropBlockId(null));
        check("renderer id accepted", CropRules.isSupportedRendererItemId("farmersdelight:entity_renderer/cabbages_stage0"));
        check("add-on renderer id accepted", CropRules.isSupportedRendererItemId("corn_delight:entity_renderer/corn_crop_stage0"));
        check("renderer id with nested path accepted", CropRules.isSupportedRendererItemId("farmersdelight:entity_renderer/rice_stage7"));
        check("other item rejected", !CropRules.isSupportedRendererItemId("farmersdelight:cabbage"));
        check("empty renderer path rejected", !CropRules.isSupportedRendererItemId("farmersdelight:entity_renderer/"));
        check("any-namespace renderer accepted (allow-list gates)", CropRules.isSupportedRendererItemId("minecraft:entity_renderer/x"));
    }

    private static void testHysteresis() {
        Hysteresis hysteresis = new Hysteresis(16.0D, 20.0D, 10.0D);
        check("initial near", hysteresis.isNear());
        check("near initial target is far", hysteresis.targetRange() == 20.0D);

        hysteresis.update(19.0D);
        check("19 stays near", hysteresis.isNear());
        check("19 target far", hysteresis.targetRange() == 20.0D);
        hysteresis.update(20.0D);
        check("20 flips to far", !hysteresis.isNear());
        check("far target near", hysteresis.targetRange() == 16.0D);
        hysteresis.update(17.0D);
        check("17 stays far", !hysteresis.isNear());
        hysteresis.update(16.0D);
        check("16 flips to near", hysteresis.isNear());
        check("near target far again", hysteresis.targetRange() == 20.0D);

        Hysteresis walking = new Hysteresis(16.0D, 20.0D, 25.0D);
        double[] distances = {10, 15, 19, 20, 21, 19, 17, 16, 15};
        double[] expectedTargets = {20, 20, 20, 16, 16, 16, 16, 20, 20};
        for (int i = 0; i < distances.length; i++) {
            walking.update(distances[i]);
            check("walk step " + i + " target", walking.targetRange() == expectedTargets[i]);
        }

        Hysteresis between = new Hysteresis(16.0D, 20.0D, 18.0D);
        check("initial between thresholds stays visible", between.isNear());
        check("initial between uses far range", between.targetRange() == 20.0D);

        Hysteresis invalid = new Hysteresis(16.0D, 20.0D, 25.0D);
        check("far initial is far", !invalid.isNear());
        check("far initial target near", invalid.targetRange() == 16.0D);
    }

    private static void testRangeMath() {
        check("one unit is 64 blocks", RangeMath.originalBlocks(1.0F) == 64.0D);
        check("default unit", RangeMath.BLOCKS_PER_VIEW_RANGE_UNIT == 64.0D);
        check("16 blocks -> 0.25", Float.valueOf(0.25F).equals(RangeMath.metadataValue(16.0D, 1.0F)));
        check("20 blocks -> 0.3125", Float.valueOf(0.3125F).equals(RangeMath.metadataValue(20.0D, 1.0F)));
        check("never send 0", RangeMath.metadataValue(64.0D, 1.0F) == null);
        check("never increase", RangeMath.metadataValue(80.0D, 1.0F) == null);
        check("zero original skipped", RangeMath.metadataValue(16.0D, 0.0F) == null);
        check("negative original skipped", RangeMath.metadataValue(16.0D, -1.0F) == null);
        check("positive finite", RangeMath.metadataValue(8.0D, 1.0F) == 0.125F);
    }

    private static void testSettingsValidation() {
        Settings good = new Settings(true, Set.of("farmersdelight:rice"), 16.0D, 20.0D, 20, 5, 2, 128, false);
        check("settings crop set", good.cropIds().contains("farmersdelight:rice"));
        checkInvalid("near <= 0", () -> new Settings(true, Set.of("a:b"), 0.0D, 20.0D, 20, 5, 2, 128, false));
        checkInvalid("far <= near", () -> new Settings(true, Set.of("a:b"), 16.0D, 16.0D, 20, 5, 2, 128, false));
        checkInvalid("scan interval < 1", () -> new Settings(true, Set.of("a:b"), 16.0D, 20.0D, 0, 5, 2, 128, false));
        checkInvalid("hysteresis < 1", () -> new Settings(true, Set.of("a:b"), 16.0D, 20.0D, 20, 0, 2, 128, false));
        checkInvalid("radius < 1", () -> new Settings(true, Set.of("a:b"), 16.0D, 20.0D, 20, 5, 0, 128, false));
        checkInvalid("max crops < 1", () -> new Settings(true, Set.of("a:b"), 16.0D, 20.0D, 20, 5, 2, 0, false));
        checkInvalid("empty crop ids", () -> new Settings(true, Set.of(), 16.0D, 20.0D, 20, 5, 2, 128, false));
        checkInvalid("blank crop id", () -> new Settings(true, Set.of(" "), 16.0D, 20.0D, 20, 5, 2, 128, false));
    }

    private static void checkInvalid(String name, Runnable action) {
        try {
            action.run();
            check(name + " rejected", false);
        } catch (IllegalArgumentException expected) {
            check(name + " rejected", true);
        }
    }

    private static void check(String name, boolean condition) {
        if (condition) {
            passed++;
        } else {
            failed++;
            System.out.println("FAIL: " + name);
        }
    }

    private LogicTest() {
    }

    // Keep List import meaningful for the test list in the report.
    static List<String> coveredAreas() {
        return List.of("crop-id allowlist (core + add-on)", "hysteresis", "metadata conversion", "settings validation");
    }
}
