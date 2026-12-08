# Core Java confirmation and explicit-template sales — local candidate

Base: 5aba6469eee6a6b8c1a4ce6298e997ae0d8901fa9a85e26e50090692a61438d3.
Branch: fix/core-template-sales-20261208.
Worktree: D:\project\DogCore-template-sales-20261208.
Read the independent CORE-CROSS-REVIEW-20261208.md before implementation. No other working tree, EconomyShop JAR/source, player chest shop, installed plugin, server config/process or remote repository changed. No production access or real items/accounts/trades.

## Java / Bedrock route
CageShop already calls ExperienceMenus.menu, whose existing renderer chooses a Java inventory menu or Bedrock form. Do not intercept third-party commands or replace that renderer. Its single-product selection reaches Core confirmSell. confirmSell now falls back to the existing menu for Java players with no Floodgate target or no Floodgate API instance; Bedrock keeps the existing ModalForm. Both confirm callbacks share a frozen material/template/price check then the same Core sell method. No payment at preview time. The current item object, enabled/permission/category/blacklist status and actual inventory identities are checked at commit. Changing selected identity or confirmed price causes rejection/reconfirmation.

## Explicit product matching and pricing
SaleIdentity is used by Core form count/take, the sell list, and merged backpack/shulker quote. Without nonblank itemData, the prior strict plain rule remains: custom/unknown identity cannot receive a vanilla material price. With explicit itemData, actual and configured display template must match material, full isSimilar metadata, and authoritative CraftEngine identity (CUSTOM requires the same nonnull custom ID; UNKNOWN is rejected). This is a generic explicit-template rule, not an item blacklist.

Merged buyback selects concrete product IDs and groups/limits/prices by ID. Same-material distinct templates remain separate lines; unrelated items are skipped. Multiple eligible entries matching the exact same stack cause merged buyback to reject that ambiguous stack rather than arbitrarily select a price. The single-product menu is an explicit product selection and uses that entry's price. Existing material exclusions, pricing multipliers, finite caps, sales tax, journal and transaction semantics remain in place. Vanilla containers retain existing protections; their actual selected contents use the same template matcher. Custom containers are not automatically traversed as vanilla containers.

Before each merged commit mutation boundary, validQuote requires the selected snapshots unchanged and a fresh identity-aware, ID-priced quote equal to the confirmed quote, including after events/closeInventory. This may require reconfirmation if newly eligible inventory contents change, instead of silently extending a sale. Form SalePlan records exact selected before/after slots and writes only after a complete plan exists. False-payment recovery restores original slot snapshots rather than constructing vanilla material stacks, preserving configured custom metadata. Restore comparisons do not depend on the identity API still being available. Conflicting external inventory writes are not blindly overwritten.

## Independently executed validation for this candidate
Offline Gradle 9.2.1 / JDK25: dogServerCoreJar; buybackIdentityRegression (11), buybackIdentityRuntimeRegression (14), buybackQuoteRuntimeRegression (29), buybackCraftEngineRegression (48), templateSalesRegression (45), verifyStage1Boundary. Build and dependency SHA256 boundary verification PASS. Existing local pinned dependencies and Maven metadata reused; no network dependency changes.

Final artifact rerun: tools/Test-TemplateSalesArtifact.ps1 with -Xverify:all, using compiled synthetic fixtures followed by final JAR in classpath and no main build/classes input. CODE_SOURCE assertions prove ShulkerBuyback, BedrockEconomyShopForm and SalePlan loaded from final JAR. TEMPLATE_SALES_PASS assertions=48 events=10 queued=25. Test/helper UI doubles are not packaged in the JAR.

New runtime tests include Java no-Floodgate-instance and normal Java/Bedrock confirm callbacks, vanilla positive and false-deposit restoration, two distinct custom templates on the same material at different entry prices, mixed vanilla plus both custom products, nonmatching/unconfigured rejection, same metadata with another custom ID rejection, actual backpack/shulker commit success and false-payment snapshot restoration, event-time identity substitution rejection, price change before confirmation rejection on both client routes, and false-payment exact custom restoration even when the fake identity API becomes unavailable.

Evidence: validation/final-build.log and validation/artifact-tests.log. Test fixtures use synthetic ItemStacks, registry/provider doubles, fake inventories, fake economy/stock/logging, queued inert I/O and UI. Java confirmation uses a recording double of the unchanged existing menu renderer; Bedrock callback runs the Cumulus valid response handler and its queued sync task. These are real new confirmation and sell/commit code paths, but not actual client clicks or a rendering test of ExperienceMenus itself. Fake CraftEngine signatures do not constitute real CraftEngine/FarmersDelight integration acceptance. Success/false-payment commits were executed; full confirm-to-PREPARED journal fsync and asynchronous completion were not. No Folia/entity lifecycle, provider exception-after-credit uncertainty or exceptional inventory setter recovery claims. No server startup/shutdown or installation was performed.

## Artifact
build-gradle/libs/DogServerCore-2.0.1.jar
SHA256: 9BB4A6BA8F4D9E3B1B9DE65A85C406DDF89183E047A47A487B55AF7CEAAC0310
Local candidate only; not merged, pushed or deployed.