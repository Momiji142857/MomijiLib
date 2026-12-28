package momijiLib.type.world.blocks.production;

import arc.Core;
import arc.Events;
import arc.audio.Sound;
import arc.graphics.Color;
import arc.graphics.g2d.Draw;
import arc.graphics.g2d.TextureRegion;
import arc.math.Angles;
import arc.math.Interp;
import arc.math.Mathf;
import arc.math.geom.Geometry;
import arc.math.geom.Vec2;
import arc.scene.actions.Actions;
import arc.scene.event.Touchable;
import arc.scene.ui.*;
import arc.scene.ui.layout.Stack;
import arc.scene.ui.layout.Table;
import arc.struct.*;
import arc.util.*;
import arc.util.io.Reads;
import arc.util.io.Writes;
import mindustry.ai.UnitCommand;
import mindustry.content.Fx;
import mindustry.core.UI;
import mindustry.ctype.UnlockableContent;
import mindustry.entities.Effect;
import mindustry.entities.Units;
import mindustry.entities.units.BuildPlan;
import mindustry.game.EventType.UnitCreateEvent;
import mindustry.gen.*;
import mindustry.graphics.Drawf;
import mindustry.graphics.Layer;
import mindustry.graphics.Pal;
import mindustry.io.TypeIO;
import mindustry.logic.LAccess;
import mindustry.type.*;
import mindustry.ui.Bar;
import mindustry.ui.Fonts;
import mindustry.ui.Styles;
import mindustry.world.Block;
import mindustry.world.Tile;
import mindustry.world.blocks.heat.HeatBlock;
import mindustry.world.blocks.heat.HeatConsumer;
import mindustry.world.blocks.liquid.Conduit;
import mindustry.world.blocks.payloads.BuildPayload;
import mindustry.world.blocks.payloads.Payload;
import mindustry.world.blocks.payloads.PayloadBlock;
import mindustry.world.blocks.payloads.UnitPayload;
import mindustry.world.blocks.production.GenericCrafter;
import mindustry.world.consumers.ConsumeItemDynamic;
import mindustry.world.consumers.ConsumeLiquidsDynamic;
import mindustry.world.consumers.ConsumePayloadDynamic;
import mindustry.world.consumers.ConsumePower;
import mindustry.world.draw.DrawBlock;
import mindustry.world.draw.DrawDefault;
import mindustry.world.meta.*;
import momijiLib.util.LocalizedLog;

import static mindustry.Vars.*;
import static momijiLib.ui.NumberFormatter.fmtNum;
import static momijiLib.ui.NumberFormatter.powerFmtNum;

/**
 * 多配方工厂方块, 每个配方可独立配置输入/输出/热量/载荷等,
 * 并与原版 {@code GenericCrafter}、{@code HeatProducer}、{@code HeatCrafter}、{@code UnitFactory} 行为对齐.
 * <p>
 * 说明: 制作推进、产物发放、液体连续输出、热量与单位出厂等代码均从官方 v160 对应类复制并按多配方需要改写;
 * 官方对应类以后若调整字段或更新逻辑, 需要手动把改动同步到本类.
 *
 * @since 2026-05-27
 * @see Block
 * @see GenericCrafter
 * @author Momiji142857 (with DeepSeek)
 */
public class MultiCrafter extends Block{

    //region 方块公共属性

    /** 所有可切换的配方列表（JSON 加载后直接赋值） */
    public Recipe[] recipes = {};

    /** 默认的制作特效（配方未配置时使用） */
    public @Nullable Effect craftEffect = Fx.none;
    /** 默认的更新特效（配方未配置时使用） */
    public @Nullable Effect updateEffect = Fx.none;
    /** 切换配方的默认特效（配方未配置时使用） */
    public @Nullable Effect switchEffect = Fx.rotateBlock;

    /** 如果为 true，液体输出满了也允许生产（排空多余液体） */
    public boolean dumpExtraLiquid = true;
    /** 是否忽略液体满导致的停产 */
    public boolean ignoreLiquidFullness = false;

    /** 热量效率上限（超过 1 的部分来自过热） */
    public float maxEfficiency = 1f;
    /** 过热倍率（超出的热量效率系数） */
    public float overheatScale = 1f;

    /** 绘制器，允许通过 JSON 自定义方块外观 */
    public DrawBlock drawer = new DrawDefault();

    /** 加成属性类型（如 Attribute.water），null 则不启用 */
    public @Nullable Attribute attribute;
    /** 基础效率 */
    public float baseEfficiency = 1f;
    /** 属性加成系数 */
    public float boostScale = 1f;
    /** 属性加成上限 */
    public float maxBoost = 1f;

    /** 所有配方中涉及的载荷类型（在 init 中初始化，供面板遍历用） */
    public Seq<UnlockableContent> allPayloadTypes = new Seq<>();

    /** itemCapacity 是否为自动推导; 自动推导时 afterPatch() 会随新配方重算, 不覆盖显式配置. */
    protected boolean autoItemCapacity;
    /** liquidCapacity 是否为自动推导; 规则同 autoItemCapacity. */
    protected boolean autoLiquidCapacity;

    //endregion

    public MultiCrafter(String name){
        super(name);
        //注意: 不要在本类中重新声明 itemCapacity 字段, 那会遮蔽 Block.itemCapacity;
        //引擎是按 block.itemCapacity (静态类型 Block) 读的, 会永远读到默认值 10.
        //这里直接写继承来的字段, -1 作为"自动计算"哨兵, 在 init() 里换算成实际容量.
        itemCapacity = -1;
        update = true;
        solid = true;
        hasItems = true;
        hasPower = true;
        hasLiquids = true;
        ambientSound = Sounds.loopMachine;
        sync = true;
        ambientSoundVolume = 0.03f;
        drawArrow = false;
        destructible = true;
        breakable = true;
        targetable = true;
        configurable = true;
        flags = EnumSet.of(BlockFlag.factory);
        logicConfigurable = true;
        saveConfig = true;
        commandable = true;
    }

    //region 初始化

    @Override
    public void init() {
        Recipe.setRecipe(recipes);
        validateRecipes();

        // 动态物品消费者：单位配方时按 unitCost 规则缩放物品需求
        consume(new ConsumeItemDynamic((MultiCrafterBuild b) -> {
            Recipe r = b.getCurrentRecipe();
            if (r == null || r.inputItems == null) return ItemStack.empty;
            if (!b.isUnitRecipe) return r.inputItems;
            float costMul = state.rules.unitCost(b.team);
            ItemStack[] result = new ItemStack[r.inputItems.length];
            for (int i = 0; i < r.inputItems.length; i++) {
                result[i] = new ItemStack(r.inputItems[i].item, Mathf.round(r.inputItems[i].amount * costMul));
            }
            return result;
        }));

        // 动态液体消费者
        consume(new ConsumeLiquidsDynamic((MultiCrafterBuild b) -> {
            Recipe r = b.getCurrentRecipe();
            return r != null && r.inputLiquids != null ? r.inputLiquids : LiquidStack.empty;
        }));

        // 动态载荷消费者
        consume(new ConsumePayloadDynamic(MultiCrafterBuild::getInputPayloadSeq));

        // 检测是否有输出电力的配方
        boolean hasOutputPower = false;
        for (Recipe r : recipes) {
            if (r.outputPower > 0) {
                hasOutputPower = true;
                break;
            }
        }
        outputsPower = hasOutputPower;

        // 检测是否有输出液体的配方
        boolean hasOutputLiquid = false;
        for (Recipe r : recipes) {
            if (r.outputLiquids != null && r.outputLiquids.length > 0) {
                hasOutputLiquid = true;
                break;
            }
        }
        outputsLiquid = hasOutputLiquid;

        // 若所有配方都不允许超速, 直接关掉方块级开关: OverdriveProjector 的 eachBlock 过滤
        // 条件和 EmpBulletType 都读 Block.canOverdrive, 关掉后会被直接跳过
        boolean anyOverdrive = false;
        for (Recipe r : recipes) {
            if (!(r.outputHeat > 0) && r.allowOverdrive) {
                anyOverdrive = true;
                break;
            }
        }
        canOverdrive = anyOverdrive;

        // 仅当存在电力需求配方时，注册动态电力消费者
        float maxPower = 0f;
        for (Recipe r : recipes) {
            if (r.inputPower > maxPower) maxPower = r.inputPower;
        }
        if (maxPower > 0) {
            consume(new DynamicConsumePower(maxPower));
        }
        // 只有存在耗电配方时才把自己标记为耗电方.
        // Block.consumesPower 默认是 true, 而"纯发电"配方不会注册 ConsumePower, consPower 会一直是 null;
        // PowerGraph.add() 走的是 outputsPower && consumesPower && !consPower.buffered 这条分支,
        // 会直接解引用 consPower 而 NPE (官方 PowerDistributor 也是显式写 consumesPower = false 来规避).
        consumesPower = maxPower > 0;

        // 自动计算物品/液体容量
        if (itemCapacity < 0) {
            autoItemCapacity = true;
            itemCapacity = deriveItemCapacity();
        }
        if (liquidCapacity < 0) {
            autoLiquidCapacity = true;
            liquidCapacity = deriveLiquidCapacity();
        }

        if (rotate) drawArrow = true;

        // 载荷输入/输出标志
        boolean hasInputPayload = false;
        boolean hasOutputPayload = false;
        for (Recipe r : recipes) {
            if (Recipe.haveInputPayloads(r)) hasInputPayload = true;
            if (Recipe.haveOutputPayloads(r)) hasOutputPayload = true;
        }

        if (!rotate && hasOutputPayload) {
            LocalizedLog.warn("log.momiji-lib.multi-crafter-force-rotate",
                              "MultiCrafter '{0}' has payload output recipes, but rotation is disabled. Forcing rotate=true.", name);
            rotate = true;
            drawArrow = true;
        }
        acceptsPayload = hasInputPayload;
        acceptsUnitPayloads = hasInputPayload;
        outputsPayload = hasOutputPayload;

        // 配方索引配置
        config(Integer.class, (MultiCrafterBuild build, Integer i) -> {
            if (build.currentRecipe != i) {
                build.switchRecipe(i);
            }
        });
        // 单位出厂命令配置
        config(UnitCommand.class, (MultiCrafterBuild build, UnitCommand cmd) -> build.command = cmd);
        configClear((MultiCrafterBuild build) -> build.command = null);

        // 按配方统一推导方块级标志、自动容量与载荷类型; afterPatch() 也复用同一入口.
        updateBlockFlagsFromRecipes();

        super.init();
    }

    /** 按当前 recipes 统一推导方块级标志与自动容量; init() 与 afterPatch() 共用. */
    protected void updateBlockFlagsFromRecipes(){
        boolean anyItem = false, anyLiquid = false, anyPower = false;
        boolean anyConsumePower = false, anyOutputPower = false;
        boolean anyOutputPayload = false, anyInputPayload = false;
        boolean anyOutputLiquid = false;
        boolean anyOverdrive = false;

        for(Recipe r : recipes){
            if(r.inputItems != null && r.inputItems.length > 0) anyItem = true;
            if(r.outputItems != null && r.outputItems.length > 0) anyItem = true;
            if(r.inputLiquids != null && r.inputLiquids.length > 0) anyLiquid = true;
            if(r.outputLiquids != null && r.outputLiquids.length > 0){
                anyLiquid = true;
                anyOutputLiquid = true;
            }
            if(r.inputPower > 0){ anyPower = true; anyConsumePower = true; }
            if(r.outputPower > 0){ anyPower = true; anyOutputPower = true; }
            if(r.outputPayloads != null && r.outputPayloads.length > 0) anyOutputPayload = true;
            if(r.inputPayloads != null && r.inputPayloads.length > 0) anyInputPayload = true;
            if(!(r.outputHeat > 0) && r.allowOverdrive) anyOverdrive = true;
        }

        hasItems = anyItem;
        hasLiquids = anyLiquid;
        hasPower = anyPower;
        // 电力标记同样要跟着配方重算: patch 可能把发电/耗电配方整段换掉,
        // 只按 init() 的结论走会让 PowerGraph 把方块分错类.
        consumesPower = anyConsumePower;
        outputsPower = anyOutputPower;
        outputsLiquid = anyOutputLiquid;
        outputsPayload = anyOutputPayload;
        canOverdrive = anyOverdrive;
        acceptsPayload = anyInputPayload;
        acceptsUnitPayloads = anyInputPayload;

        // 自动推导的容量需要跟着配方重算; JSON 显式配置的容量保持不动.
        if(autoItemCapacity) itemCapacity = hasItems ? deriveItemCapacity() : 0;
        if(autoLiquidCapacity) liquidCapacity = hasLiquids ? deriveLiquidCapacity() : 0f;
        rebuildPayloadTypes();
    }

    /** 按当前配方自动推导物品总容量, 与 init() 的旧逻辑保持一致. */
    protected int deriveItemCapacity(){
        int maxItemCap = 10;
        for (Recipe r : recipes) {
            if (r.inputItems != null) for (ItemStack s : r.inputItems)
                maxItemCap = Math.max(maxItemCap, s.amount * 2);
            if (r.outputItems != null) for (ItemStack s : r.outputItems)
                maxItemCap = Math.max(maxItemCap, s.amount * 2);
        }
        return maxItemCap;
    }

    /** 按当前配方自动推导液体容量, 与 init() 的旧逻辑保持一致. */
    protected float deriveLiquidCapacity(){
        float maxLiquidCap = 1f;
        for (Recipe r : recipes) {
            if (r.inputLiquids != null) for (LiquidStack stack : r.inputLiquids)
                maxLiquidCap = Math.max(maxLiquidCap, stack.amount * 60f);
            if (r.outputLiquids != null) for (LiquidStack stack : r.outputLiquids)
                maxLiquidCap = Math.max(maxLiquidCap, stack.amount * 60f);
        }
        return Mathf.round(10f * maxLiquidCap);
    }

    /** 重新收集所有配方中出现过的载荷类型, init()/afterPatch() 共用. */
    protected void rebuildPayloadTypes(){
        Seq<UnlockableContent> types = new Seq<>();
        for (Recipe r : recipes) {
            if (r.inputPayloads != null) {
                for (PayloadStack stack : r.inputPayloads) {
                    if (!types.contains(stack.item)) types.add(stack.item);
                }
            }
            if (r.outputPayloads != null) {
                for (PayloadStack stack : r.outputPayloads) {
                    if (!types.contains(stack.item)) types.add(stack.item);
                }
            }
        }
        allPayloadTypes = types;
    }

    /**
     * 启动期整理配方: 过滤掉 null 配方、非法时长以及 null/物品为空的栈,
     * 保证后续 setStats()/craft()/shouldConsume() 不会在运行时 NPE 或除零.
     */
    protected void validateRecipes(){
        if (recipes == null) {
            LocalizedLog.warn("log.momiji-lib.multi-crafter-recipes-null",
                              "MultiCrafter '{0}': recipes is null, using an empty recipe list.", name);
            recipes = new Recipe[0];
            return;
        }
        for (int i = 0; i < recipes.length; i++) {
            Recipe r = recipes[i];
            if (r == null) {
                LocalizedLog.warn("log.momiji-lib.multi-crafter-recipe-null",
                                  "MultiCrafter '{0}': recipe #{1} is null, replaced with a blank recipe.", name, i);
                recipes[i] = new Recipe();
                continue;
            }
            if (!(r.craftTime > 0f) || Float.isInfinite(r.craftTime)) {
                LocalizedLog.warn("log.momiji-lib.multi-crafter-invalid-craft-time",
                                  "MultiCrafter '{0}': recipe #{1} has invalid craftTime {2}, replaced with a blank recipe.",
                                  name, i, r.craftTime);
                recipes[i] = new Recipe();
                continue;
            }
            r.inputItems = validateItemStacks(r.inputItems, i, "inputItems");
            r.outputItems = validateItemStacks(r.outputItems, i, "outputItems");
            r.inputLiquids = validateLiquidStacks(r.inputLiquids, i, "inputLiquids");
            r.outputLiquids = validateLiquidStacks(r.outputLiquids, i, "outputLiquids");
            r.inputPayloads = validatePayloadStacks(r.inputPayloads, i, "inputPayloads");
            r.outputPayloads = validatePayloadStacks(r.outputPayloads, i, "outputPayloads");
            if (r.liquidOutputDirections == null || r.liquidOutputDirections.length == 0) {
                r.liquidOutputDirections = new int[]{-1};
            }
        }
    }

    private @Nullable ItemStack[] validateItemStacks(ItemStack[] stacks, int recipeIndex, String field){
        if (stacks == null) return null;
        Seq<ItemStack> result = new Seq<>();
        for (ItemStack stack : stacks) {
            if (stack == null || stack.item == null || stack.amount <= 0) {
                LocalizedLog.warn("log.momiji-lib.multi-crafter-invalid-item-stack",
                                  "MultiCrafter '{0}': recipe #{1} field {2} has an invalid ItemStack, skipped.", name, recipeIndex, field);
                continue;
            }
            result.add(stack);
        }
        return result.isEmpty() ? null : result.toArray(ItemStack.class);
    }

    private @Nullable LiquidStack[] validateLiquidStacks(LiquidStack[] stacks, int recipeIndex, String field){
        if (stacks == null) return null;
        Seq<LiquidStack> result = new Seq<>();
        for (LiquidStack stack : stacks) {
            if (stack == null || stack.liquid == null || stack.amount <= 0f) {
                LocalizedLog.warn("log.momiji-lib.multi-crafter-invalid-liquid-stack",
                                  "MultiCrafter '{0}': recipe #{1} field {2} has an invalid LiquidStack, skipped.", name, recipeIndex, field);
                continue;
            }
            result.add(stack);
        }
        return result.isEmpty() ? null : result.toArray(LiquidStack.class);
    }

    private @Nullable PayloadStack[] validatePayloadStacks(PayloadStack[] stacks, int recipeIndex, String field){
        if (stacks == null) return null;
        Seq<PayloadStack> result = new Seq<>();
        for (PayloadStack stack : stacks) {
            if (stack == null || stack.item == null || stack.amount <= 0) {
                LocalizedLog.warn("log.momiji-lib.multi-crafter-invalid-payload-stack",
                                  "MultiCrafter '{0}': recipe #{1} field {2} has an invalid PayloadStack, skipped.", name, recipeIndex, field);
                continue;
            }
            result.add(stack);
        }
        return result.isEmpty() ? null : result.toArray(PayloadStack.class);
    }

    //endregion

    //region 统计信息

    @Override
    public void setStats() {
        stats.add(Stat.size, "@x@", size, size);
        if (synthetic()) {
            stats.add(Stat.health, health, StatUnit.none);
            if (armor > 0) stats.add(Stat.armor, armor, StatUnit.none);
        }
        if (canBeBuilt() && requirements.length > 0) {
            stats.add(Stat.buildTime, buildTime / 60, StatUnit.seconds);
            stats.add(Stat.buildCost, StatValues.items(false, requirements));
        }
        if (instantTransfer) {
            stats.add(Stat.maxConsecutive, 2, StatUnit.none);
        }
        for (var c : consumers) {
            c.display(stats);
        }
        if (hasLiquids) stats.add(Stat.liquidCapacity, liquidCapacity, StatUnit.liquidUnits);
        if (hasItems && itemCapacity > 0) stats.add(Stat.itemCapacity, itemCapacity, StatUnit.items);

        // 显示每个配方的输入/输出/时间/超速
        stats.add(Stat.output, table -> {
            table.clearChildren();
            table.left();

            for (int i = 0; i < recipes.length; i++) {
                Recipe rec = recipes[i];
                int finalI = i;
                int colspan = Recipe.calcColspan(rec);

                table.table(Styles.grayPanel, t -> {
                    t.left().defaults().left();

                    // 检查输出载荷中的单位状态
                    boolean hasBanned = false, hasLocked = false;
                    if (rec.outputPayloads != null) {
                        for (PayloadStack stack : rec.outputPayloads) {
                            if (stack.item instanceof UnitType unit) {
                                if (unit.isBanned()) {
                                    hasBanned = true;
                                    break;
                                } else if (!unit.unlockedNow()) {
                                    hasLocked = true;
                                }
                            }
                        }
                    }

                    t.add("[accent]" + Core.bundle.get("momiji-lib-multicrafter.recipe-title", "Recipe") + " " + (finalI + 1) + "[]").colspan(colspan).padTop(4).padBottom(4).left();
                    t.row();

                    if (hasBanned) {
                        t.image(Icon.cancel).color(Pal.remove).size(40f).growX().center();
                    } else if (hasLocked) {
                        t.image(Icon.lock).color(Pal.darkerGray).size(40f).growX().center();
                    } else {
                        boolean hasInput = (rec.inputItems != null && rec.inputItems.length > 0) || (rec.inputLiquids != null && rec.inputLiquids.length > 0)
                                || rec.inputPower > 0 || rec.inputHeat > 0 || (rec.inputPayloads != null && rec.inputPayloads.length > 0);
                        if (hasInput) {
                            t.add("[lightgray]" + Core.bundle.get("stat.input") + ":[]");
                            if (rec.inputItems != null) for (ItemStack s : rec.inputItems)
                                t.add(StatValues.displayItem(s.item, s.amount, rec.craftTime, true)).pad(5);
                            if (rec.inputLiquids != null) for (LiquidStack s : rec.inputLiquids)
                                t.add(StatValues.displayLiquid(s.liquid, s.amount * 60f, true)).pad(5);
                            if (rec.inputPayloads != null) for (PayloadStack s : rec.inputPayloads)
                                t.add(displayPayload(s.item, s.amount, rec.craftTime, true)).pad(5);
                            if (rec.inputPower > 0)
                                t.table(p -> StatValues.number(rec.inputPower * 60f, StatUnit.powerSecond).display(p)).pad(5);
                            if (rec.inputHeat > 0)
                                t.table(h -> StatValues.number(rec.inputHeat, StatUnit.heatUnits).display(h)).pad(5);
                            t.row();
                        }

                        boolean hasOutput = (rec.outputItems != null && rec.outputItems.length > 0)
                                || (rec.outputLiquids != null && rec.outputLiquids.length > 0)
                                || rec.outputHeat > 0 || rec.outputPower > 0
                                || (rec.outputPayloads != null && rec.outputPayloads.length > 0);
                        if (hasOutput) {
                            t.add("[lightgray]" + Core.bundle.get("stat.output") + ":[]");
                            if (rec.outputItems != null) for (ItemStack s : rec.outputItems)
                                t.add(StatValues.displayItem(s.item, s.amount, rec.craftTime, true)).pad(5);
                            if (rec.outputLiquids != null) for (LiquidStack s : rec.outputLiquids)
                                t.add(StatValues.displayLiquid(s.liquid, s.amount * 60f, true)).pad(5);
                            if (rec.outputPayloads != null) for (PayloadStack s : rec.outputPayloads)
                                t.add(displayPayload(s.item, s.amount, rec.craftTime, true)).pad(5);
                            if (rec.outputPower > 0)
                                t.table(p -> StatValues.number(rec.outputPower * 60f, StatUnit.powerSecond).display(p)).pad(5);
                            if (rec.outputHeat > 0)
                                t.table(h -> StatValues.number(rec.outputHeat, StatUnit.heatUnits).display(h)).pad(5);
                            t.row();
                        }

                        boolean overdriveAllowed = !(rec.outputHeat > 0) && rec.allowOverdrive;
                        t.table(info -> {
                            info.left();
                            info.add("[lightgray]" + Core.bundle.get("stat.productiontime") + ":[] " + Strings.autoFixed(rec.craftTime / 60f, 3) + " " + Core.bundle.get("unit.seconds"));
                            info.add("  [lightgray]" + Core.bundle.get("momiji-lib-multicrafter.can-overdrive", "Can overdrive")
                                             + ":[] " + (overdriveAllowed ? Core.bundle.get("yes") : Core.bundle.get("no")));
                        }).colspan(colspan).padTop(4).left();
                    }
                }).growX().pad(5).row();
            }
        });
    }

    //endregion

    //region 状态栏

    @Override
    public void setBars() {
        addBar("health", entity -> new Bar("stat.health", Pal.health, entity::healthf).blink(Color.white));

        // 电力输入条
        addBar("powerInput", (MultiCrafterBuild e) -> {
            Recipe r = e.getCurrentRecipe();
            if (r == null || r.inputPower <= 0) return null;
            return new Bar(
                    () -> {
                        //超速会提高每秒耗电, 显示方式与原版 PowerGenerator/ImpactReactor 一致
                        float recipePower = r.inputPower * 60f * e.timeScale();
                        float status = e.power.status;
                        float available = recipePower * status;
                        if (status >= 1f && e.efficiency >= 1f)
                            return StatUnit.powerSecond.icon + "- " + powerFmtNum(recipePower);
                        return StatUnit.powerSecond.icon + "- " +
                                powerFmtNum(available) + "/" + fmtNum(recipePower) +
                                " [lightgray]| " + Strings.autoFixed(e.efficiency * 100, 1) + "%[]";
                    },
                    () -> Pal.powerBar,
                    () -> e.power.status
            );
        });

        // 电力输出条
        addBar("powerOutput", (MultiCrafterBuild e) -> {
            Recipe r = e.getCurrentRecipe();
            if (r == null || r.outputPower <= 0) return null;
            return new Bar(
                    () -> {
                        //超速同样影响实际产出
                        float recipeOutput = r.outputPower * 60f * e.timeScale();
                        //getPowerProduction() 返回的是每 tick 的量, 需要 *60 换算成每秒
                        float actualOutput = e.getPowerProduction() * 60f * e.timeScale();
                        if (e.efficiency >= 1f)
                            return StatUnit.powerSecond.icon + "+ " + powerFmtNum(recipeOutput);
                        return StatUnit.powerSecond.icon + "+ " +
                                powerFmtNum(actualOutput) + "/" + fmtNum(recipeOutput) +
                                " [lightgray]| " + Strings.autoFixed(e.efficiency * 100, 1) + "%[]";
                    },
                    () -> Pal.powerBar,
                    () -> e.efficiency
            );
        });

        // 物品存储条
        addBar("items", (MultiCrafterBuild e) -> {
            Recipe r = e.getCurrentRecipe();
            if (r == null || (!Recipe.haveItems(r) && e.items.total() == 0)) return null;
            return new Bar(
                    () -> Core.bundle.format("bar.items", e.items.total()),
                    () -> Pal.items,
                    () -> (float) e.items.total() / itemCapacity
            );
        });

        // 液体存储条
        ObjectSet<Liquid> allLiquids = new ObjectSet<>();
        for (Recipe r : recipes) {
            if (r.inputLiquids != null) for (LiquidStack stack : r.inputLiquids) allLiquids.add(stack.liquid);
            if (r.outputLiquids != null) for (LiquidStack stack : r.outputLiquids) allLiquids.add(stack.liquid);
        }
        int liqIdx = 0;
        for (Liquid liq : allLiquids) {
            addBar("liquid" + liqIdx, (MultiCrafterBuild e) -> {
                Recipe r = e.getCurrentRecipe();
                if (r == null || !Recipe.haveLiquids(r)) return null;
                boolean found = false;
                if (r.inputLiquids != null) for (LiquidStack s : r.inputLiquids) if (s.liquid == liq) { found = true; break; }
                if (!found && r.outputLiquids != null) for (LiquidStack s : r.outputLiquids) if (s.liquid == liq) { found = true; break; }
                if (!found) return null;
                return new Bar(
                        () -> {
                            float current = e.liquids.get(liq);
                            float fill = current / liquidCapacity;
                            String icon = " " + Fonts.getUnicodeStr(liq.name);
                            if (fill > 0.99f) return liq.localizedName + icon + " " + fmtNum(current);
                            return liq.localizedName  + icon + " " + fmtNum(current) + "/" + fmtNum(liquidCapacity)
                                    + " [lightgray]| " + Strings.autoFixed(fill * 100f, 1) + "%[]";
                        },
                        liq::barColor,
                        () -> e.liquids.get(liq) / liquidCapacity
                );
            });
            liqIdx++;
        }

        // 热量输入/输出条
        addBar("heatInput", (MultiCrafterBuild e) -> {
            Recipe r = e.getCurrentRecipe();
            if (r == null || r.inputHeat <= 0) return null;
            return new Bar(
                    () -> {
                        boolean hasOutput = r.outputHeat > 0;
                        String label = hasOutput ? Core.bundle.get("stat.input") + Core.bundle.get("bar.heat") : Core.bundle.get("bar.heat");
                        float heatVal = e.heat;
                        float heatReq = r.inputHeat;
                        if (heatVal > heatReq)
                            return label + " " + fmtNum(heatVal) + " [lightgray]| " + Strings.autoFixed(e.efficiencyScale() * 100f, 1) + "%[]";
                        return label + " " + fmtNum(heatVal) + "/" + fmtNum(heatReq)
                                + " [lightgray]| " + Strings.autoFixed(e.efficiencyScale() * 100f, 1) + "%[]";
                    },
                    () -> Pal.lightOrange,
                    () -> e.heat / r.inputHeat
            );
        });
        addBar("heatOutput", (MultiCrafterBuild e) -> {
            Recipe r = e.getCurrentRecipe();
            if (r == null || r.outputHeat <= 0) return null;
            return new Bar(
                    () -> {
                        boolean hasInput = r.inputHeat > 0;
                        String label = hasInput ? Core.bundle.get("stat.output") + Core.bundle.get("bar.heat") : Core.bundle.get("bar.heat");
                        float heatVal = e.heatOutput;
                        float heatReq = r.outputHeat;
                        if (heatVal >= heatReq)
                            return label + " " + fmtNum(heatVal) + " (100%)";
                        return label + " " + fmtNum(heatVal) + "/" + fmtNum(heatReq)
                                + " [lightgray]| " + Strings.autoFixed(heatVal / heatReq * 100f, 1) + "%[]";
                    },
                    () -> Pal.lightOrange,
                    () -> e.heatOutput / r.outputHeat
            );
        });

        // 单位上限条
        ObjectSet<UnitType> unitTypes = new ObjectSet<>();
        for (Recipe r : recipes) {
            if (r.outputPayloads != null) {
                for (PayloadStack stack : r.outputPayloads) {
                    if (stack.item instanceof UnitType ut) unitTypes.add(ut);
                }
            }
        }
        int idx = 0;
        for (UnitType type : unitTypes) {
            addBar("unitOutput" + idx, (MultiCrafterBuild e) -> {
                Recipe r = e.getCurrentRecipe();
                if (r == null || !Recipe.haveOutputPayloads(r)) return null;
                boolean found = false;
                for (PayloadStack s : r.outputPayloads) {
                    if (s.item == type) { found = true; break; }
                }
                if (!found) return null;
                return new Bar(
                        () -> Core.bundle.format("bar.unitcap",
                                                 Fonts.getUnicodeStr(type.name),
                                                 e.team.data().countType(type),
                                                 type.useUnitCap ? Units.getStringCap(e.team) : "∞"
                        ),
                        () -> Pal.power,
                        () -> type.useUnitCap ? (float) e.team.data().countType(type) / Units.getCap(e.team) : 1f
                );
            });
            idx++;
        }

        // 生产进度条
        addBar("progress", (MultiCrafterBuild e) -> new Bar(
                () -> {
                    String icon;
                    Recipe r = e.getCurrentRecipe();
                    if (r != null && r.outputPayloads != null && r.outputPayloads.length > 0) {
                        icon = String.valueOf(Iconc.units);
                    } else if (r != null && r.outputPower > 0) {
                        icon = String.valueOf(Iconc.power);
                    } else {
                        icon = String.valueOf(Iconc.crafting);
                    }
                    float p = e.progress();
                    float aps = e.getActualProgressPerSecond();
                    float remainSec = aps > 0.00001f ? (1f - p) / aps : 5994f;

                    String timeStr;
                    if (remainSec >= 60f) {
                        timeStr = Strings.autoFixed(remainSec / 60f, 2) + "[]min";
                    } else {
                        timeStr = Strings.autoFixed(remainSec, 2) + "[]s";
                    }
                    return icon + " " + (int) (p * 100) + "% [orange]" + timeStr;
                },
                () -> Pal.ammo,
                e::progress
        ));
    }

    @Override
    public boolean rotatedOutput(int fromX, int fromY, Tile destination) {
        if (!(destination.build instanceof Conduit.ConduitBuild)) return false;
        Building crafter = world.build(fromX, fromY);
        if (crafter == null) return false;
        if (crafter instanceof MultiCrafterBuild build) {
            Recipe rec = build.getCurrentRecipe();
            if (rec == null || rec.outputLiquids == null) return false;
            int relative = Mathf.mod(crafter.relativeTo(destination) - crafter.rotation, 4);
            for (int dir : rec.liquidOutputDirections) {
                if (dir == -1 || dir == relative) return false;
            }
        }
        return true;
    }

    //endregion

    //region 工具方法

    public static Table displayPayload(UnlockableContent content, int amount, float craftTime, boolean showName) {
        Table t = new Table();
        t.add(StatValues.stack(content, amount, !showName));
        t.add((showName ? content.localizedName + "\n" : "") +
                      "[lightgray]" + Strings.autoFixed(amount / (craftTime / 60f), 3) +
                      StatUnit.perSecond.localized()).padLeft(2).padRight(5).style(Styles.outlineLabel);
        return t;
    }

    //endregion

    //region 渲染与补丁

    @Override
    public void load(){
        super.load();
        drawer.load(this);
    }

    @Override
    public void drawPlanRegion(BuildPlan plan, Eachable<BuildPlan> list){
        drawer.drawPlan(this, plan, list);
    }

    @Override
    public TextureRegion[] icons(){
        return drawer.finalIcons(this);
    }

    @Override
    public void getRegionsToOutline(Seq<TextureRegion> out){
        drawer.getRegionsToOutline(this, out);
    }

    @Override
    public void drawOverlay(float x, float y, int rotation){
        Recipe rec = null;

        Building b = world.buildWorld(x, y);
        if(b instanceof MultiCrafterBuild build){
            //已建成的建筑: 用它当前的配方
            rec = build.getCurrentRecipe();
        }else if(recipes.length > 0){
            //放置预览: 新建筑会被套用 block.lastConfig (见 Block.nextConfig / InputHandler), 为空则用默认的 0 号配方
            int idx = (lastConfig instanceof Integer i && i >= 0 && i < recipes.length) ? i : 0;
            rec = recipes[idx];
        }

        if(rec == null || rec.outputLiquids == null) return;

        for(int i = 0; i < rec.outputLiquids.length; i++){
            int dir = rec.liquidOutputDirections.length > i ? rec.liquidOutputDirections[i] : -1;
            if(dir != -1){
                Draw.rect(
                        rec.outputLiquids[i].liquid.fullIcon,
                        x + Geometry.d4x(dir + rotation) * (size * tilesize / 2f + 4),
                        y + Geometry.d4y(dir + rotation) * (size * tilesize / 2f + 4),
                        8f, 8f
                );
            }
        }
    }

    @Override
    public boolean outputsItems() {
        return super.outputsItems();
    }

    @Override
    public void afterPatch(){
        super.afterPatch();
        // 配方可能被 patch 替换过: 先展开简写, 再校验并重算方块级状态.
        Recipe.setRecipe(recipes);
        validateRecipes();
        updateBlockFlagsFromRecipes();
    }

    //endregion

    //region 配方定义

    public static class Recipe {
        public @Nullable ItemStack[] inputItems;
        public @Nullable LiquidStack[] inputLiquids;
        public float inputPower;
        public float inputHeat;
        public @Nullable PayloadStack[] inputPayloads;

        public @Nullable ItemStack[] outputItems;
        public @Nullable LiquidStack[] outputLiquids;
        public float outputPower;
        public float outputHeat;
        public @Nullable PayloadStack[] outputPayloads;

        public float craftTime = 80f;
        public boolean allowOverdrive = true;
        public float warmupSpeed = 0.019f;

        public @Nullable Effect craftEffect;
        public @Nullable Effect updateEffect;
        public float updateEffectChance = 0.04f;
        public float updateEffectSpread = 4f;
        public @Nullable Effect switchEffect;
        public @Nullable Sound craftSound;
        public @Nullable Sound updateSound;

        public int inputPayloadCapacity = 0;
        public float inputPayloadMultiplier = 2f;
        public int outputPayloadQueueLimit = -1;

        public int[] liquidOutputDirections = {-1};

        public @Nullable ItemStack outputItem;
        public @Nullable LiquidStack outputLiquid;
        public @Nullable ItemStack inputItem;
        public @Nullable LiquidStack inputLiquid;

        public static void setRecipe(Recipe[] recipes) {
            if (recipes == null) return;
            for (Recipe r : recipes) {
                if (r == null) continue;
                if (r.inputItems == null && r.inputItem != null)
                    r.inputItems = new ItemStack[]{r.inputItem};
                if (r.inputLiquids == null && r.inputLiquid != null)
                    r.inputLiquids = new LiquidStack[]{r.inputLiquid};
                if (r.outputItems == null && r.outputItem != null)
                    r.outputItems = new ItemStack[]{r.outputItem};
                if (r.outputLiquids == null && r.outputLiquid != null)
                    r.outputLiquids = new LiquidStack[]{r.outputLiquid};
                if (r.outputLiquid == null && r.outputLiquids != null && r.outputLiquids.length > 0)
                    r.outputLiquid = r.outputLiquids[0];
                if (r.inputLiquid == null && r.inputLiquids != null && r.inputLiquids.length > 0)
                    r.inputLiquid = r.inputLiquids[0];
            }
        }

        public static boolean havePower(Recipe r) { return r.inputPower > 0 || r.outputPower > 0; }
        public static boolean haveItems(Recipe r) { return (r.inputItems != null && r.inputItems.length > 0) || (r.outputItems != null && r.outputItems.length > 0); }
        public static boolean haveLiquids(Recipe r) { return (r.inputLiquids != null && r.inputLiquids.length > 0) || (r.outputLiquids != null && r.outputLiquids.length > 0); }
        public static boolean haveInputPayloads(Recipe r) { return r.inputPayloads != null && r.inputPayloads.length > 0; }
        public static boolean haveOutputPayloads(Recipe r) { return r.outputPayloads != null && r.outputPayloads.length > 0; }

        private static int calcColspan(Recipe rec) {
            int inputCount = 0, outputCount = 0;
            if (rec.inputItems != null) inputCount += rec.inputItems.length;
            if (rec.inputLiquids != null) inputCount += rec.inputLiquids.length;
            if (rec.inputPayloads != null) inputCount += rec.inputPayloads.length;
            inputCount += 2;
            if (rec.outputItems != null) outputCount += rec.outputItems.length;
            if (rec.outputLiquids != null) outputCount += rec.outputLiquids.length;
            if (rec.outputPayloads != null) outputCount += rec.outputPayloads.length;
            outputCount += 2;
            return Math.max(1, Math.max(inputCount, outputCount)) + 2;
        }

        // ============ 便捷构建方法 ============

        public Recipe consumeItem(Item item, int amount) {
            inputItems = addToArray(inputItems, new ItemStack(item, amount));
            return this;
        }

        public Recipe consumeItems(ItemStack... stacks) {
            for (ItemStack stack : stacks) {
                inputItems = addToArray(inputItems, stack);
            }
            return this;
        }

        public Recipe consumeLiquid(Liquid liquid, float amount) {
            inputLiquids = addToArray(inputLiquids, new LiquidStack(liquid, amount));
            return this;
        }

        public Recipe consumeLiquids(LiquidStack... stacks) {
            for (LiquidStack stack : stacks) {
                inputLiquids = addToArray(inputLiquids, stack);
            }
            return this;
        }

        public Recipe consumePower(float powerPerTick) {
            inputPower = powerPerTick;
            return this;
        }

        public Recipe consumeHeat(float heat) {
            inputHeat = heat;
            return this;
        }

        public Recipe consumePayload(UnlockableContent item, int amount) {
            inputPayloads = addToArray(inputPayloads, new PayloadStack(item, amount));
            return this;
        }

        public Recipe consumePayloads(PayloadStack... stacks) {
            for (PayloadStack stack : stacks) {
                inputPayloads = addToArray(inputPayloads, stack);
            }
            return this;
        }

        public Recipe outputItem(Item item, int amount) {
            outputItems = addToArray(outputItems, new ItemStack(item, amount));
            return this;
        }

        public Recipe outputItems(ItemStack... stacks) {
            for (ItemStack stack : stacks) {
                outputItems = addToArray(outputItems, stack);
            }
            return this;
        }

        public Recipe outputLiquid(Liquid liquid, float amount) {
            outputLiquids = addToArray(outputLiquids, new LiquidStack(liquid, amount));
            return this;
        }

        public Recipe outputLiquids(LiquidStack... stacks) {
            for (LiquidStack stack : stacks) {
                outputLiquids = addToArray(outputLiquids, stack);
            }
            return this;
        }

        public Recipe outputPower(float power) {
            outputPower = power;
            return this;
        }

        public Recipe outputHeat(float heat) {
            outputHeat = heat;
            return this;
        }

        public Recipe outputPayload(UnlockableContent item, int amount) {
            outputPayloads = addToArray(outputPayloads, new PayloadStack(item, amount));
            return this;
        }

        public Recipe outputPayloads(PayloadStack... stacks) {
            for (PayloadStack stack : stacks) {
                outputPayloads = addToArray(outputPayloads, stack);
            }
            return this;
        }

        @SuppressWarnings("unchecked")
        private static <T> T[] addToArray(T[] original, T element) {
            if(element == null){
                throw new IllegalArgumentException("Recipe 数组不允许添加 null 元素");
            }
            if (original == null) {
                T[] arr = (T[]) java.lang.reflect.Array.newInstance(element.getClass(), 1);
                arr[0] = element;
                return arr;
            }
            T[] newArray = java.util.Arrays.copyOf(original, original.length + 1);
            newArray[original.length] = element;
            return newArray;
        }
    }

    //endregion

    //region 建筑实体

    public class MultiCrafterBuild extends Building implements HeatBlock, HeatConsumer{

        // ---- 配方 ----
        public int currentRecipe;
        private Recipe currentRecipeObj;

        // ---- 配方派生属性缓存 ----
        public float craftTime = 80f;
        /** 当前配方是否允许被超速, 由 refreshFromRecipe() 从配方推导 (注意与 Block.canOverdrive 区分) */
        public boolean overdriveAllowed = true;
        public float warmupSpeed = 0.019f;
        public @Nullable Effect currentCraftEffect;
        public @Nullable Effect currentUpdateEffect;
        public float currentUpdateEffectChance = 0.04f;
        public float currentUpdateEffectSpread = 4f;
        public @Nullable Effect currentSwitchEffect;
        public boolean isUnitRecipe;

        // ---- 热量 ----
        public float heat;
        public float heatOutput;
        public float[] sideHeat = new float[4];

        // ---- 生产进度 ----
        public float progress;
        public float totalProgress;
        public float warmup;
        public float warmupRate = 0.15f;

        // ---- 属性加成 ----
        public float attrsum;

        // ---- 载荷 ----
        public PayloadSeq inputPayloads = new PayloadSeq();
        private final Seq<PayloadStack> cachedInputPayloadSeq = new Seq<>();
        public final Seq<Payload> outputPayloads = new Seq<>();
        /** 切配方后从旧输入载荷转来的待回收载荷; 优先级低于当前配方输出, 不参与 outputPayloadQueueLimit 判定. */
        private final Seq<Payload> recycledPayloads = new Seq<>();
        /** 当前正在向外移动的载荷; null 时按 当前产物 > 回收载荷 的顺序重新选择. */
        private @Nullable Payload activePayload;
        /** 是否正被载荷搬运 (与 PayloadBlockBuild.carried 同义), 被搬走时不应吐出内部载荷 */
        public boolean carried;
        private Recipe lastRecipe;

        // ---- 载荷移动动画 ----
        private final Vec2 payVector = new Vec2();
        private float payRotation;
        public final float payloadSpeed = 0.7f;
        /** 与原版 PayloadBlock 一致 (3f) */
        public final float payloadRotateSpeed = 3f;

        // ---- 单位指令 ----
        public @Nullable Vec2 commandPos;
        public @Nullable UnitCommand command;

        // ---- UI 缓存 ----
        private TextButton.TextButtonStyle recipeButtonStyle;

        // ---- 输入缓存 ----
        private final ObjectSet<Item> acceptedItems = new ObjectSet<>();
        private final ObjectSet<Liquid> acceptedLiquids = new ObjectSet<>();

        // ---- 载荷面板变化标记 ----
        private boolean payloadsChanged = true;
        /** 上一次 updateTile() 看到的输入载荷总数, 用于检测动态消费导致的计数变化. */
        private int lastInputPayloadTotal = -1;

        // ============ 公共访问 ============

        public Recipe getCurrentRecipe() { return currentRecipeObj; }

        public Seq<PayloadStack> getInputPayloadSeq() {
            if (lastRecipe == currentRecipeObj) return cachedInputPayloadSeq;
            lastRecipe = currentRecipeObj;
            cachedInputPayloadSeq.clear();
            if (currentRecipeObj != null && currentRecipeObj.inputPayloads != null)
                cachedInputPayloadSeq.addAll(currentRecipeObj.inputPayloads);
            return cachedInputPayloadSeq;
        }

        // ============ 核心更新 ============

        @Override
        public void updateTile() {
            if (currentRecipeObj != null && currentRecipeObj.inputHeat > 0)
                heat = calculateHeat(sideHeat);

            // 如果当前配方输出的单位被禁用，自动取消配方
            if (currentRecipeObj != null && currentRecipeObj.outputPayloads != null) {
                boolean banned = false;
                for (PayloadStack stack : currentRecipeObj.outputPayloads) {
                    if (stack.item instanceof UnitType unit && unit.isBanned()) {
                        banned = true;
                        break;
                    }
                }
                if (banned) {
                    switchRecipe(-1);
                }
            }

            if (currentRecipeObj == null) {
                // 没有配方时不参与生产; 只排空已有载荷/残留物.
                // 不能继续累加 progress: craft() 在无配方时会提前返回, 进度永远不会被 %= 1 清零.
                progress = 0f;
                warmup = Mathf.approachDelta(warmup, 0f, warmupSpeed);
                totalProgress += warmup * delta();
                heatOutput = Mathf.approachDelta(heatOutput, 0f, warmupRate * delta());
                moveOutPayload();
                dumpOutputs();
                updatePayloadChangeFlag();
                return;
            }

            if (efficiency > 0) {
                float buildMul = isUnitRecipe ? state.rules.unitBuildSpeed(team) : 1f;
                progress += getProgressIncrease(craftTime) * buildMul;
                warmup = Mathf.approachDelta(warmup, warmupTarget(), warmupSpeed);

                if (currentRecipeObj != null && currentRecipeObj.outputLiquids != null) {
                    float inc = getProgressIncrease(1f);
                    for (LiquidStack output : currentRecipeObj.outputLiquids) {
                        handleLiquid(this, output.liquid, Math.min(output.amount * inc, liquidCapacity - liquids.get(output.liquid)));
                    }
                }

                if (wasVisible && currentUpdateEffect != null && Mathf.chanceDelta(currentUpdateEffectChance)) {
                    currentUpdateEffect.at(
                            x + Mathf.range(size * currentUpdateEffectSpread),
                            y + Mathf.range(size * currentUpdateEffectSpread));
                }
                if (currentRecipeObj != null && currentRecipeObj.updateSound != null && Mathf.chanceDelta(currentUpdateEffectChance)) {
                    currentRecipeObj.updateSound.at(x, y);
                }
            } else {
                warmup = Mathf.approachDelta(warmup, 0f, warmupSpeed);
            }

            // 与官方 GenericCrafter 一致: 总进度在停机降温时也继续按 warmup 推进, 动画不会突然停住.
            totalProgress += warmup * delta();

            if (currentRecipeObj != null && currentRecipeObj.outputHeat > 0)
                heatOutput = Mathf.approachDelta(heatOutput, currentRecipeObj.outputHeat * efficiency, warmupRate * delta());
            else
                heatOutput = Mathf.approachDelta(heatOutput, 0, warmupRate * delta());

            moveOutPayload();
            if (progress >= 1f) craft();
            dumpOutputs();
            updatePayloadChangeFlag();
        }

        /** 动态消费者消耗输入载荷不会经过任何现有 helper, 这里用总数变化兜底刷新载荷面板. */
        private void updatePayloadChangeFlag(){
            int total = inputPayloads.total();
            if(total != lastInputPayloadTotal){
                lastInputPayloadTotal = total;
                payloadsChanged = true;
            }
        }

        public float warmupTarget() {
            if (currentRecipeObj == null || currentRecipeObj.inputHeat <= 0) return 1f;
            return Mathf.clamp(heat / currentRecipeObj.inputHeat);
        }

        // ============ 载荷输出 ============

        /** 当前配方是否配置了载荷输出; 有输出时完全暂停待回收载荷的送出. */
        private boolean recipeOutputsPayload(){
            return currentRecipeObj != null && currentRecipeObj.outputPayloads != null && currentRecipeObj.outputPayloads.length > 0;
        }

        /** 当前配方产物优先于待回收的旧输入载荷; 当前配方有载荷输出时不再回落到回收队列. */
        private Seq<Payload> priorityPayloadQueue(){
            return recipeOutputsPayload() || !outputPayloads.isEmpty() ? outputPayloads : recycledPayloads;
        }

        private Payload frontPayload(){
            Seq<Payload> queue = priorityPayloadQueue();
            return queue.isEmpty() ? null : queue.first();
        }

        private boolean containsPayload(Seq<Payload> queue, Payload payload){
            for(int i = 0; i < queue.size; i++){
                if(queue.get(i) == payload) return true;
            }
            return false;
        }

        /**
         * 选择当前正在移动的载荷. 当前配方有产物时会立刻抢占正在移动的回收载荷,
         * 把回收载荷放回建筑中心, 等产物队列清空后再重新开始送出.
         */
        private Payload activePayload(){
            Payload next = frontPayload();
            if(next == null){
                if(activePayload != null){
                    activePayload.set(x, y, rotdeg());
                    payVector.setZero();
                }
                activePayload = null;
                return null;
            }
            if(next != activePayload){
                if(activePayload != null){
                    activePayload.set(x, y, rotdeg());
                }
                payVector.setZero();
                payRotation = rotdeg();
                activePayload = next;
            }
            return next;
        }

        private void removeActivePayload(){
            Payload p = activePayload;
            if(p == null) return;
            if(removePayload(outputPayloads, p) || removePayload(recycledPayloads, p)){
                activePayload = null;
            }
        }

        /** 切到带载荷输出的配方时立刻停止回收载荷的动画/显示, 不留一帧停留在出口. */
        private void suspendRecycledPayloadIfNeeded(){
            if(recipeOutputsPayload() && activePayload != null && containsPayload(recycledPayloads, activePayload)){
                activePayload.set(x, y, rotdeg());
                payVector.setZero();
                activePayload = null;
            }
        }

        private boolean removePayload(Seq<Payload> queue, Payload payload){
            for(int i = 0; i < queue.size; i++){
                if(queue.get(i) == payload){
                    queue.remove(i);
                    return true;
                }
            }
            return false;
        }

        public void moveOutPayload() {
            Payload p = activePayload();
            if (p == null) return;

            //与 PayloadBlockBuild.updateTile() 一致: 死掉的载荷必须丢掉, 否则会永远堵在队首;
            //配合默认的 outputPayloadQueueLimit = -1 会让工厂永久停产
            if (p.isDead()) {
                removeActivePayload();
                payloadsChanged = true;
                payVector.setZero();
                return;
            }
            p.update(null, this);

            Vec2 dest = Tmp.v1.trns(rotdeg(), size * tilesize / 2f);
            payRotation = Angles.moveToward(payRotation, rotdeg(), payloadRotateSpeed * delta());
            payVector.approach(dest, payloadSpeed * delta());
            p.set(x + payVector.x, y + payVector.y, payRotation);

            Building front = front();
            boolean canDump = front == null || !front.tile.solid();
            boolean canMove = front != null && (front.block.outputsPayload || front.block.acceptsPayload);

            if (canDump && !canMove) {
                PayloadBlock.pushOutput(p, 1f - (payVector.dst(dest) / (size * tilesize / 2f)));
            }

            if (payVector.within(dest, 0.001f)) {
                payVector.clamp(-size * tilesize / 2f, -size * tilesize / 2f, size * tilesize / 2f, size * tilesize / 2f);
                if (canMove) {
                    if (movePayload(p)) {
                        removeActivePayload();
                        payloadsChanged = true;
                        payVector.setZero();
                    }
                } else if (canDump) {
                    float tx = Angles.trnsx(p.rotation(), 0.1f);
                    float ty = Angles.trnsy(p.rotation(), 0.1f);
                    p.set(p.x() + tx, p.y() + ty, p.rotation());
                    if (p.dump()) {
                        removeActivePayload();
                        payloadsChanged = true;
                        payVector.setZero();
                    } else {
                        p.set(p.x() - tx, p.y() - ty, p.rotation());
                    }
                }
            }
        }

        // ============ 生产完成 ============

        public void craft() {
            if (currentRecipeObj == null) return;
            consume();

            if (currentRecipeObj.outputItems != null) {
                for (ItemStack output : currentRecipeObj.outputItems) {
                    for (int i = 0; i < output.amount; i++) offload(output.item);
                }
            }

            if (currentRecipeObj.outputPayloads != null) {
                for (PayloadStack stack : currentRecipeObj.outputPayloads) {
                    for (int i = 0; i < stack.amount; i++) {
                        Payload p = createPayload(stack.item);
                        if (p != null) {
                            outputPayloads.add(p);

                            if (p instanceof UnitPayload up) {
                                Unit unit = up.unit;
                                if (unit.isCommandable()) {
                                    if (commandPos != null) unit.command().commandPosition(commandPos);
                                    unit.command().command(command == null && unit.type.defaultCommand != null ? unit.type.defaultCommand : command);
                                }
                            }

                            if (p instanceof UnitPayload) {
                                Events.fire(new UnitCreateEvent(((UnitPayload) p).unit, this));
                            }
                            if (payVector.isZero()) {
                                payVector.setZero();
                                payRotation = rotdeg();
                            }
                        }
                    }
                }
            }

            if (currentCraftEffect != null && wasVisible) currentCraftEffect.at(x, y);
            if (currentRecipeObj.craftSound != null && wasVisible) currentRecipeObj.craftSound.at(x, y);
            payloadsChanged = true;
            progress %= 1f;
        }

        public Payload createPayload(UnlockableContent content) {
            if (content instanceof Block b) return new BuildPayload(b, team);
            else if (content instanceof UnitType unitType) return new UnitPayload(unitType.create(team));
            LocalizedLog.warn("log.momiji-lib.multi-crafter-uncreatable-payload",
                              "MultiCrafter {0}: payload output is configured with content {1} that cannot be created.", block.name, content);
            return null;
        }

        // ============ 输出 ============

        public void dumpOutputs() {
            // 计时器必须每 tick 都推进: 原写法把它放在 outputItems != null 的条件里,
            // "当前配方没有物品产物"时永远走不到下面那段残留物排出
            boolean dumped = timer(timerDump, dumpTime / timeScale);

            if (currentRecipeObj != null && currentRecipeObj.outputLiquids != null) {
                for (int i = 0; i < currentRecipeObj.outputLiquids.length; i++) {
                    int dir = currentRecipeObj.liquidOutputDirections.length > i
                              ? currentRecipeObj.liquidOutputDirections[i] : -1;
                    dumpLiquid(currentRecipeObj.outputLiquids[i].liquid, 2f, dir);
                }
            }

            if (!dumped) return;

            if (currentRecipeObj != null && currentRecipeObj.outputItems != null) {
                for (ItemStack output : currentRecipeObj.outputItems) {
                    dump(output.item);
                }
            }

            // 切换配方后, 上一个配方留下的物品会滞留在仓库里: acceptItem() 只收当前配方的输入,
            // 上面也只排当前配方的产物, 于是这些残留物永远出不去, 还会一直占着容量.
            // 这里把"不属于当前配方输入"的物品都排出去; 没有选中配方时等于清空.
            if (items != null && items.total() > 0) {
                for (Item item : content.items()) {
                    if (items.get(item) > 0 && !acceptedItems.contains(item)) dump(item);
                }
            }
        }

        // ============ 配置界面 ============

        private void buildRecipeButtonContent(Table btnTable, Recipe rec, int recipeNum) {
            btnTable.left().defaults().left();
            btnTable.add(String.valueOf(recipeNum)).width(24f).right()
                    .padRight(8f).padLeft(8f).color(Color.lightGray);

            btnTable.table(iconRow -> {
                iconRow.left().defaults().left();

                if (rec.inputItems != null) for (ItemStack s : rec.inputItems)
                    iconRow.image(s.item.uiIcon).size(24f).pad(2);
                if (rec.inputLiquids != null) for (LiquidStack s : rec.inputLiquids)
                    iconRow.image(s.liquid.uiIcon).size(24f).pad(2);
                if (rec.inputPayloads != null) for (PayloadStack s : rec.inputPayloads)
                    iconRow.image(s.item.uiIcon).size(24f).pad(2);
                if (rec.inputPower > 0)
                    iconRow.add(StatUnit.powerSecond.icon).style(Styles.outlineLabel).fontScale(1.3f).pad(2);
                if (rec.inputHeat > 0)
                    iconRow.add(StatUnit.heatUnits.icon).style(Styles.outlineLabel).fontScale(1.3f).pad(2);

                iconRow.image(Icon.right).size(24f).pad(6).scaling(Scaling.fit);

                if (rec.outputItems != null) for (ItemStack s : rec.outputItems)
                    iconRow.image(s.item.uiIcon).size(24f).pad(2);
                if (rec.outputLiquids != null) for (LiquidStack s : rec.outputLiquids)
                    iconRow.image(s.liquid.uiIcon).size(24f).pad(2);
                if (rec.outputPayloads != null) for (PayloadStack s : rec.outputPayloads)
                    iconRow.image(s.item.uiIcon).size(24f).pad(2);
                if (rec.outputPower > 0)
                    iconRow.add(StatUnit.powerSecond.icon).style(Styles.outlineLabel).fontScale(1.25f).pad(2);
                if (rec.outputHeat > 0)
                    iconRow.add(StatUnit.heatUnits.icon).style(Styles.outlineLabel).fontScale(1.25f).pad(2);
            });
        }

        private boolean hasAvailableCommands() {
            if (currentRecipeObj == null || currentRecipeObj.outputPayloads == null) return false;
            for (PayloadStack stack : currentRecipeObj.outputPayloads) {
                if (stack.item instanceof UnitType ut && ut.commands.size > 0) {
                    return true;
                }
            }
            return false;
        }

        private void buildCommandUI(Table parent) {
            if (!hasAvailableCommands()) return;

            parent.row();
            Table commands = new Table();
            commands.top().left();

            Runnable rebuildCommands = () -> {
                commands.clear();
                UnitType unitType = getCommandableUnitType();
                if (unitType != null) {
                    commands.background(Styles.black6);
                    ButtonGroup<ImageButton> group = new ButtonGroup<>();
                    group.setMinCheckCount(0);
                    int cols = 3;
                    Seq<UnitCommand> list = unitType.commands;

                    commands.image(Tex.whiteui, Pal.gray).height(4f).growX().colspan(cols).row();

                    for (int i = 0; i < list.size; i++) {
                        UnitCommand cmd = list.get(i);
                        ImageButton button = commands.button(
                                cmd.getIcon(),
                                Styles.clearNoneTogglei,
                                40f,
                                () -> configure(cmd)
                        ).tooltip(cmd.localized()).group(group).get();

                        button.update(() -> button.setChecked(
                                command == cmd || (command == null && unitType.defaultCommand == cmd)));

                        if (i % cols == cols - 1) commands.row();
                    }
                }
            };
            rebuildCommands.run();
            parent.add(commands).fillX().left().padTop(4f);
        }

        @Override
        public void buildConfiguration(Table table) {
            showPayloadPanel();

            table.clearChildren();
            table.background(Styles.black6);
            table.top().left();
            table.margin(2f);

            Table content = new Table();
            content.top().left();

            if (recipeButtonStyle == null) {
                recipeButtonStyle = new TextButton.TextButtonStyle() {{
                    up = Styles.none;
                    over = Styles.flatOver;
                    down = Styles.flatDown;
                    checked = Styles.flatDown;
                    font = Fonts.def;
                    fontColor = Color.white;
                    disabledFontColor = Color.gray;
                }};
            }

            // 构建所有配方按钮
            for (int i = 0; i < recipes.length; i++) {
                final int idx = i;
                Recipe rec = recipes[i];

                if (rec.outputPayloads != null) {
                    boolean hidden = false;
                    for (PayloadStack stack : rec.outputPayloads) {
                        if (stack.item instanceof UnitType unit) {
                            if (!unit.unlockedNow() || unit.isBanned()) {
                                hidden = true;
                                break;
                            }
                        }
                    }
                    if (hidden) continue;
                }

                TextButton btn = new TextButton("");
                btn.clearChildren();
                btn.setStyle(recipeButtonStyle);
                buildRecipeButtonContent(btn, rec, i + 1);

                btn.clicked(() -> {
                    configure(currentRecipe == idx ? -1 : idx);
                    deselect();
                });
                btn.update(() -> btn.setChecked(currentRecipe == idx));
                content.add(btn).growX().pad(0);
                content.row();
            }

            // 配方列表滚动面板
            ScrollPane pane = new ScrollPane(content, Styles.smallPane);
            // 不能调 setFlickScroll(false): 它会移除 flickScrollListener, 而那是触摸拖拽滚动的唯一入口,
            // 手机上没有滚轮可以兜底, 配方列表就会无法滑动 (官方 ItemSelection 也保持默认 true).
            pane.setScrollingDisabled(true, false);
            pane.setOverscroll(false, false);
            pane.exited(() -> {
                if (pane.hasScroll()) {
                    Core.scene.setScrollFocus(null);
                }
            });

            table.add(pane).maxHeight(130f).growX();

            // 单位出厂命令 UI
            buildCommandUI(table);
        }

        private @Nullable UnitType getCommandableUnitType() {
            if (currentRecipeObj == null || currentRecipeObj.outputPayloads == null) return null;
            for (PayloadStack stack : currentRecipeObj.outputPayloads) {
                if (stack.item instanceof UnitType ut && ut.commands.size > 0) {
                    return ut;
                }
            }
            return null;
        }

        @Override
        public boolean onConfigureBuildTapped(Building other) {
            if (this == other) {
                deselect();
                return false;
            }
            return true;
        }

        // ============ 配方切换 ============

        private void switchRecipe(int idx) {
            if (idx < -1 || idx >= recipes.length) idx = -1;
            if (currentRecipe == idx) return;
            currentRecipe = idx;
            progress = 0f;
            heatOutput = 0f;
            refreshFromRecipe();
            partitionOutputPayloadsByRecipe();
            releaseUnusedInputPayloads();
            payloadsChanged = true;
            suspendRecycledPayloadIfNeeded();

            Effect effect = currentSwitchEffect != null ? currentSwitchEffect : switchEffect;
            effect.at(x, y, block.size);
            updateProximity();
        }

        /** 当前配方是否接受这种输入载荷. */
        private boolean acceptsInputPayload(UnlockableContent content){
            if(currentRecipeObj == null || currentRecipeObj.inputPayloads == null) return false;
            for(PayloadStack stack : currentRecipeObj.inputPayloads){
                if(stack.item == content) return true;
            }
            return false;
        }

        /**
         * 切配方后把新配方不再需要的输入载荷转成实际 Payload 放入回收队列,
         * 之后在当前配方输出队列为空时走正常的 moveOutPayload() 流程送出; 不再直接摧毁它们.
         */
        private void releaseUnusedInputPayloads(){
            if(inputPayloads.total() == 0) return;
            boolean changed = releaseUnusedInputPayloads(allPayloadTypes);
            if(changed) payloadsChanged = true;
        }

        private boolean releaseUnusedInputPayloads(Seq<? extends UnlockableContent> types){
            boolean changed = false;
            for(UnlockableContent type : types){
                int amount = inputPayloads.get(type);
                if(amount <= 0 || acceptsInputPayload(type)) continue;

                for(int i = 0; i < amount; i++){
                    Payload payload = createPayload(type);
                    // 不调用 destroyed(): 载荷只是从输入栏转到回收队列, 由正常的输出流程送走或留在队列中.
                    if(payload != null) recycledPayloads.add(payload);
                    inputPayloads.remove(type, 1);
                    changed = true;
                }
            }
            return changed;
        }

        private void refreshFromRecipe() {
            Recipe rec = (currentRecipe >= 0 && currentRecipe < recipes.length) ? recipes[currentRecipe] : null;
            currentRecipeObj = rec;

            if (rec == null) {
                craftTime = 80f;
                overdriveAllowed = false;
                warmupSpeed = 0.019f;
                currentCraftEffect = craftEffect;
                currentUpdateEffect = null;
                currentUpdateEffectChance = 0.04f;
                currentUpdateEffectSpread = 4f;
                currentSwitchEffect = null;
                isUnitRecipe = false;
            } else {
                craftTime = rec.craftTime;
                overdriveAllowed = !(rec.outputHeat > 0) && rec.allowOverdrive;
                warmupSpeed = rec.warmupSpeed;
                currentCraftEffect = rec.craftEffect != null ? rec.craftEffect : craftEffect;
                currentUpdateEffect = rec.updateEffect != null ? rec.updateEffect : updateEffect;
                currentUpdateEffectChance = rec.updateEffectChance;
                currentUpdateEffectSpread = rec.updateEffectSpread;
                currentSwitchEffect = rec.switchEffect != null ? rec.switchEffect : switchEffect;

                boolean unit = false;
                if (rec.outputPayloads != null) {
                    for (PayloadStack ps : rec.outputPayloads) {
                        if (ps.item instanceof UnitType) { unit = true; break; }
                    }
                }
                isUnitRecipe = unit;
            }
            lastRecipe = null;

            // 更新允许输入缓存
            acceptedItems.clear();
            acceptedLiquids.clear();
            if (rec != null) {
                if (rec.inputItems != null) {
                    for (ItemStack stack : rec.inputItems) {
                        acceptedItems.add(stack.item);
                    }
                }
                if (rec.inputLiquids != null) {
                    for (LiquidStack stack : rec.inputLiquids) {
                        acceptedLiquids.add(stack.liquid);
                    }
                }
            }

            // 配方切换时检查命令兼容性
            if (command != null && currentRecipeObj != null && currentRecipeObj.outputPayloads != null) {
                boolean supported = false;
                for (PayloadStack stack : currentRecipeObj.outputPayloads) {
                    if (stack.item instanceof UnitType ut && ut.commands.contains(command)) {
                        supported = true;
                        break;
                    }
                }
                if (!supported) command = null;
            }

            //切到不允许超速的配方时, 立刻清掉残留的增益增幅;
            //只清 >1 的部分, 不干扰 <1 的减速 (applySlowdown 是另一条通道)
            if (!overdriveAllowed && timeScale > 1f) {
                timeScale = 1f;
                timeScaleDuration = 0f;
            }
        }

        public float getActualProgressPerSecond() {
            if (currentRecipeObj == null) return 0f;
            float inc = getProgressIncrease(craftTime);
            if (isUnitRecipe) inc *= state.rules.unitBuildSpeed(team);
            return inc / Time.delta * 60f;
        }

        // ============ 生产条件 ============

        @Override
        public boolean shouldConsume() {
            if (currentRecipeObj == null) return false;
            if (currentRecipeObj.inputHeat > 0 && heat <= 0) return false;

            if (currentRecipeObj.outputItems != null) {
                for (ItemStack s : currentRecipeObj.outputItems) {
                    if (items.get(s.item) + s.amount > itemCapacity) return false;
                }
            }

            if (currentRecipeObj.outputLiquids != null && !ignoreLiquidFullness) {
                boolean allFull = true;
                for (LiquidStack s : currentRecipeObj.outputLiquids) {
                    if (liquids.get(s.liquid) >= liquidCapacity - 0.001f) {
                        if (!dumpExtraLiquid) return false;
                    } else allFull = false;
                }
                if (allFull) return false;
            }

            if (currentRecipeObj.outputPayloads != null) {
                int limit = currentRecipeObj.outputPayloadQueueLimit;
                if (limit == -1) {
                    if (!outputPayloads.isEmpty()) return false;
                } else if (limit > 0) {
                    int toProduce = 0;
                    for (PayloadStack stack : currentRecipeObj.outputPayloads) toProduce += stack.amount;
                    if (outputPayloads.size + toProduce > limit) return false;
                } else {
                    return false;
                }
            }

            return enabled;
        }

        // ============ 序列化 ============

        @Override
        public void write(Writes w) {
            super.write(w);
            w.i(currentRecipe);
            inputPayloads.write(w);
            w.f(payVector.x);
            w.f(payVector.y);
            w.f(payRotation);
            // 存档格式保持原来的单个载荷列表: 先写当前产物, 再写待回收载荷.
            w.i(outputPayloads.size + recycledPayloads.size);
            for (Payload p : outputPayloads) Payload.write(p, w);
            for (Payload p : recycledPayloads) Payload.write(p, w);
            w.f(heatOutput);
            w.f(heat);
            w.f(progress);
            w.f(warmup);
            TypeIO.writeVecNullable(w, commandPos);
            TypeIO.writeCommand(w, command);
        }

        @Override
        public void read(Reads r, byte revision) {
            super.read(r, revision);
            currentRecipe = r.i();
            if (currentRecipe >= recipes.length || currentRecipe < -1) currentRecipe = -1;
            inputPayloads.read(r);
            payVector.set(r.f(), r.f());
            payRotation = r.f();
            outputPayloads.clear();
            recycledPayloads.clear();
            // 输出载荷列表来自存档, 最多保留 64 个; 超出部分仍从流中读掉以保持后续字段对齐.
            int rawSize = r.i();
            int size = Mathf.clamp(rawSize, 0, 64);
            for (int i = 0; i < rawSize; i++) {
                Payload p = Payload.read(r);
                if (i < size && p != null) outputPayloads.add(p);
            }
            heatOutput = r.f();
            heat = r.f();
            progress = r.f();
            warmup = r.f();
            commandPos = TypeIO.readVecNullable(r);
            command = TypeIO.readCommand(r);
            refreshFromRecipe();
            partitionOutputPayloadsByRecipe();
        }

        /** 当前配方配置的输出载荷中是否包含这种内容. */
        private boolean isCurrentRecipeOutputPayload(UnlockableContent content){
            if(currentRecipeObj == null || currentRecipeObj.outputPayloads == null) return false;
            for(PayloadStack stack : currentRecipeObj.outputPayloads){
                if(stack.item == content) return true;
            }
            return false;
        }

        /** 读档时所有载荷都放在原列表格式中; 读完后按当前配方区分当前产物和待回收载荷. */
        private void partitionOutputPayloadsByRecipe(){
            for(int i = 0; i < outputPayloads.size; ){
                Payload payload = outputPayloads.get(i);
                if(isCurrentRecipeOutputPayload(payload.content())){
                    i++;
                }else{
                    outputPayloads.remove(i);
                    recycledPayloads.add(payload);
                }
            }
            activePayload = null;
            payloadsChanged = true;
        }

        // ============ 效率与热量接口 ============

        @Override
        public float efficiencyScale() {
            if (currentRecipeObj == null || currentRecipeObj.inputHeat <= 0) return 1f;
            float over = Math.max(heat - currentRecipeObj.inputHeat, 0f);
            return Math.min(Mathf.clamp(heat / currentRecipeObj.inputHeat) + over / currentRecipeObj.inputHeat * overheatScale, maxEfficiency);
        }

        @Override
        public float heat() { return heatOutput; }
        @Override
        public float heatFrac() { return (currentRecipeObj != null && currentRecipeObj.outputHeat > 0) ? heatOutput / currentRecipeObj.outputHeat : 0f; }
        @Override
        public float[] sideHeat() { return sideHeat; }
        @Override
        public float heatRequirement() { return currentRecipeObj != null ? currentRecipeObj.inputHeat : 0f; }

        // ============ 重写方法 ============

        /**
         * 当前配方不允许超速时直接拒绝外部增幅, 让 timeScale 全程保持 1:
         * 这样 delta()/edelta() 都是原速, 耗电、产出、液体输出、dump 节流全部自然正确,
         * 不需要在别的地方再判断. 也不影响 applySlowdown() 那条独立的减速通道.
         */
        @Override
        public void applyBoost(float intensity, float duration) {
            if (overdriveAllowed) {
                super.applyBoost(intensity, duration);
            }
        }

        @Override
        public Object config() { return currentRecipe; }

        @Override
        public void placed() {
            super.placed();
            refreshFromRecipe();
        }

        @Override
        public boolean acceptItem(Building source, Item item) {
            if (currentRecipeObj == null) return false;
            return acceptedItems.contains(item) && items.get(item) < itemCapacity;
        }

        @Override
        public boolean acceptLiquid(Building source, Liquid liquid) {
            if (currentRecipeObj == null) return false;
            return acceptedLiquids.contains(liquid) && liquids.get(liquid) < liquidCapacity;
        }

        @Override
        public float warmup() { return warmup; }
        @Override
        public float totalProgress() { return totalProgress; }
        @Override
        public float getPowerProduction() { return (currentRecipeObj != null && currentRecipeObj.outputPower > 0) ? currentRecipeObj.outputPower * efficiency : 0f; }
        @Override
        public float progress() { return Mathf.clamp(progress); }

        @Override
        public float getProgressIncrease(float baseTime) {
            float scale = 1f;
            if (currentRecipeObj != null && currentRecipeObj.outputLiquids != null && !ignoreLiquidFullness) {
                float scaling = 1f, max = 0f;
                for (var s : currentRecipeObj.outputLiquids) {
                    float value = (liquidCapacity - liquids.get(s.liquid)) / (s.amount * edelta());
                    scaling = Math.min(scaling, value);
                    max = Math.max(max, value);
                }
                scale = dumpExtraLiquid ? Math.min(max, 1f) : scaling;
            }
            return super.getProgressIncrease(baseTime) * scale * efficiencyMultiplier();
        }

        @Override
        public void onProximityUpdate() {
            super.onProximityUpdate();
            if (attribute != null) attrsum = sumAttribute(attribute, tile.x, tile.y);
            //重新回到世界里就不再是被搬运状态 (原版靠 drawTeamTop() 清, 但本类重写了 draw() 不会调到它)
            carried = false;
        }

        public float efficiencyMultiplier() {
            if (attribute == null) return 1f;
            return baseEfficiency + Math.min(maxBoost, boostScale * attrsum) + attribute.env();
        }

        @Override
        public void pickedUp() {
            attrsum = 0f;
            warmup = 0f;
            //被载荷单位整体搬走, 此时 onRemoved() 不能把内部载荷吐出来 (与 PayloadBlockBuild 一致)
            carried = true;
        }

        /** 被载荷放下时由 BuildPayload.place() 调用, 此时重新回到世界 */
        @Override
        public void dropped() {
            super.dropped();
            carried = false;
        }

        // ============ 载荷输入接口 ============

        @Override
        public boolean acceptPayload(Building source, Payload payload) {
            if (currentRecipeObj == null || currentRecipeObj.inputPayloads == null) return false;
            var content = payload.content();
            for (var stack : currentRecipeObj.inputPayloads) {
                if (stack.item == content) {
                    if (currentRecipeObj.inputPayloadCapacity != 0)
                        return inputPayloads.get(content) < currentRecipeObj.inputPayloadCapacity;
                    else
                        return inputPayloads.get(content) < stack.amount * currentRecipeObj.inputPayloadMultiplier;
                }
            }
            return false;
        }

        @Override
        public void handlePayload(Building source, Payload payload) {
            var content = payload.content();
            Fx.payloadDeposit.at(x, y);
            //注意: 这里不能调 unit.remove(). 单位被拾起时 BuildingComp.handleUnitPayload()
            //已经 remove() 过一次(单位计数 -1), 抛出时 UnitPayload.dump() 又会 add() 回去(+1);
            //再 remove() 一次会把队伍单位计数多减一次, 影响单位上限判定和显示
            inputPayloads.add(content, 1);
            payloadsChanged = true;
        }

        @Override
        public Payload getPayload() { return frontPayload(); }
        @Override
        public Payload takePayload() {
            Payload p = frontPayload();
            if(p == null) return null;
            if(!outputPayloads.isEmpty()) outputPayloads.remove(0);
            else recycledPayloads.remove(0);
            if(activePayload == p){
                activePayload = null;
                payVector.setZero();
            }
            payloadsChanged = true;
            return p;
        }
        @Override
        public PayloadSeq getPayloads() { return inputPayloads; }

        // ============ 逻辑控制 ============

        @Override
        public Object senseObject(LAccess sensor) {
            if (sensor == LAccess.config) return currentRecipe;
            return super.senseObject(sensor);
        }

        @Override
        public double sense(LAccess sensor) {
            if (sensor == LAccess.progress) return progress();
            if (sensor == LAccess.totalLiquids && currentRecipeObj != null
                    && currentRecipeObj.outputLiquids != null && currentRecipeObj.outputLiquids.length > 0) {
                return liquids.get(currentRecipeObj.outputLiquids[0].liquid);
            }
            return super.sense(sensor);
        }

        @Override
        public void control(LAccess type, double p1, double p2, double p3, double p4) {
            if (type == LAccess.config) {
                int idx = (int) p1;
                if (idx >= -1 && idx < recipes.length) switchRecipe(idx);
                return;
            }
            super.control(type, p1, p2, p3, p4);
        }

        // ============ 渲染 ============

        @Override
        public void draw() {
            drawer.draw(this);

            if (currentRecipeObj != null && currentRecipeObj.outputPayloads != null) {
                for (PayloadStack stack : currentRecipeObj.outputPayloads) {
                    if (stack.item instanceof UnitType unitType) {
                        Draw.draw(Layer.blockOver, () ->
                                Drawf.construct(this, unitType, rotdeg() - 90f, progress, 1f, totalProgress));
                        break;
                    }
                }
            }

            Payload drawn = activePayload != null ? activePayload : frontPayload();
            if (drawn != null) {
                Draw.z(Layer.blockOver);
                drawn.draw();
            }
        }

        @Override
        public void drawLight() {
            super.drawLight();
            drawer.drawLight(this);
        }

        @Override
        public boolean shouldAmbientSound() {
            return efficiency > 0;
        }

        /** 在建筑左上角绘制当前配方编号，与原版兵工厂/分类器的风格一致 */
        @Override
        public void drawSelect(){
            super.drawSelect();

            if(currentRecipeObj != null && currentRecipe >= 0){
                float dx = x - size * tilesize / 2f;
                float dy = y + size * tilesize / 2f;

                float oldSclX = Fonts.outline.getData().scaleX;
                float oldSclY = Fonts.outline.getData().scaleY;
                Fonts.outline.getData().setScale(0.25f);

                Fonts.outline.draw("[accent]" + (currentRecipe + 1), dx, dy, Align.topLeft);

                Fonts.outline.getData().setScale(oldSclX, oldSclY);
            }
        }

        /** 仅在当前配方输出可命令单位时返回 true */
        @Override
        public boolean isCommandable(){
            if(currentRecipeObj == null || currentRecipeObj.outputPayloads == null) return false;
            for(PayloadStack stack : currentRecipeObj.outputPayloads){
                if(stack.item instanceof UnitType ut && ut.commands.size > 0){
                    return true;
                }
            }
            return false;
        }

        // ============ 载荷面板 ============

        private @Nullable Table payloadPanel;
        private float payloadEmptyTime;
        private final Seq<UnlockableContent> displayedTypes = new Seq<>();
        private final ObjectFloatMap<UnlockableContent> shrinkHoldTimes = new ObjectFloatMap<>();

        private void showPayloadPanel() {
            if (payloadPanel != null && payloadPanel.getScene() != null) return;

            payloadPanel = new Table(Tex.inventory);
            payloadPanel.touchable = Touchable.disabled;
            payloadPanel.setTransform(true);
            payloadPanel.margin(4f);

            rebuildPayloadPanel(true);
            if (payloadPanel == null) return;

            payloadPanel.setScale(0f, 1f);
            payloadPanel.actions(Actions.scaleTo(1f, 1f, 0.07f, Interp.pow3Out));
            payloadPanel.visible = true;
            ui.hudGroup.addChild(payloadPanel);
            positionPayloadPanel();

            payloadEmptyTime = 0f;
            shrinkHoldTimes.clear();

            payloadPanel.update(() -> {
                if (!isValid() || state.isMenu() || control.input.config.getSelected() != this) {
                    hidePayloadPanel();
                    return;
                }

                // 仅在载荷变化时更新
                if (payloadsChanged) {
                    payloadsChanged = false;

                    ObjectMap<UnlockableContent, Integer> current = collectAllPayloads();
                    boolean empty = current.isEmpty();

                    if (empty) {
                        payloadEmptyTime += Time.delta;
                        if (payloadEmptyTime >= 120f) {
                            hidePayloadPanel();
                            return;
                        }
                    } else {
                        payloadEmptyTime = 0f;

                        boolean needRebuild = false;

                        for (var entry : current.entries()) {
                            if (!displayedTypes.contains(entry.key)) {
                                needRebuild = true;
                                break;
                            }
                        }

                        for (int i = displayedTypes.size - 1; i >= 0; i--) {
                            UnlockableContent type = displayedTypes.get(i);
                            if (current.containsKey(type)) {
                                shrinkHoldTimes.put(type, 0f);
                            } else {
                                float time = shrinkHoldTimes.get(type, 0f) + Time.delta;
                                shrinkHoldTimes.put(type, time);
                                if (time >= 120f) {
                                    needRebuild = true;
                                }
                            }
                        }

                        if (needRebuild) {
                            rebuildPayloadPanel(false);
                        }
                    }
                }

                positionPayloadPanel();
            });
            payloadsChanged = true;
        }

        private void rebuildPayloadPanel(boolean initial) {
            if (payloadPanel == null) return;

            ObjectMap<UnlockableContent, Integer> current = collectAllPayloads();

            displayedTypes.clear();
            for (var entry : current.entries()) {
                displayedTypes.add(entry.key);
            }
            for (UnlockableContent type : shrinkHoldTimes.keys()) {
                if (!displayedTypes.contains(type) && shrinkHoldTimes.get(type, 0f) < 120f) {
                    displayedTypes.add(type);
                }
            }

            if (displayedTypes.isEmpty()) {
                payloadPanel.clearChildren();
                payloadEmptyTime = 0f;
                if (initial) {
                    payloadPanel.remove();
                    payloadPanel = null;
                }
                return;
            }

            payloadPanel.clearChildren();
            int cols = 3, index = 0;
            for (UnlockableContent c : displayedTypes) {
                Stack stack = new Stack();
                stack.add(new Image(c.uiIcon).setScaling(Scaling.fit));
                stack.add(new Table(t -> t.left().bottom()
                                          .label(() -> UI.formatAmount(getPayloadCount(c)))
                                          .style(Styles.outlineLabel)));
                payloadPanel.add(stack).size(40f).pad(4f);
                if (++index % cols == 0) payloadPanel.row();
            }
        }

        private int getPayloadCount(UnlockableContent content) {
            int count = inputPayloads.get(content);
            count += countPayloads(outputPayloads, content);
            count += countPayloads(recycledPayloads, content);
            return count;
        }

        private int countPayloads(Seq<Payload> queue, UnlockableContent content){
            int count = 0;
            for (Payload p : queue) {
                if (p instanceof UnitPayload up && up.unit.type == content) count++;
                else if (p instanceof BuildPayload bp && bp.block() == content) count++;
            }
            return count;
        }

        private void addPayloadCounts(Seq<Payload> queue, ObjectMap<UnlockableContent, Integer> map){
            for (Payload p : queue) {
                if (p instanceof UnitPayload up) {
                    UnitType unitType = up.unit.type;
                    map.put(unitType, map.get(unitType, 0) + 1);
                } else if (p instanceof BuildPayload bp) {
                    Block block = bp.block();
                    map.put(block, map.get(block, 0) + 1);
                }
            }
        }

        private ObjectMap<UnlockableContent, Integer> collectAllPayloads() {
            ObjectMap<UnlockableContent, Integer> map = new ObjectMap<>();
            for (UnlockableContent type : allPayloadTypes) {
                int count = inputPayloads.get(type);
                if (count > 0) map.put(type, count);
            }
            addPayloadCounts(outputPayloads, map);
            addPayloadCounts(recycledPayloads, map);
            return map;
        }

        private void positionPayloadPanel() {
            if (payloadPanel == null) return;
            if (payloadPanel.parent != ui.hudGroup) {
                payloadPanel.remove();
                ui.hudGroup.addChild(payloadPanel);
            }
            float offsetY = 54f;
            Vec2 v = Core.input.mouseScreen(x + size * tilesize / 2f, y + size * tilesize / 2f);
            payloadPanel.pack();
            payloadPanel.setPosition(v.x, v.y + offsetY, Align.topLeft);
        }

        private void hidePayloadPanel() {
            if (payloadPanel == null) return;
            Table panel = payloadPanel;
            payloadPanel = null;
            displayedTypes.clear();
            shrinkHoldTimes.clear();
            panel.actions(Actions.sequence(
                    Actions.scaleTo(0f, 1f, 0.06f, Interp.pow3Out),
                    Actions.run(panel::remove)
            ));
        }

        @Override
        public void onRemoved() {
            super.onRemoved();
            if (payloadPanel != null) {
                payloadPanel.clearActions();
                payloadPanel.remove();
                payloadPanel = null;
            }

            //与 PayloadBlockBuild.onRemoved() 一致: 拆除时把还没送出去的载荷吐回世界;
            //被载荷整体搬走(carried)时保留内容物; dump 不下来的(比如单位堆叠)直接销毁
            if (!carried && (!outputPayloads.isEmpty() || !recycledPayloads.isEmpty())) {
                for (Payload p : outputPayloads) {
                    if (!p.dump()) p.destroyed();
                }
                for (Payload p : recycledPayloads) {
                    if (!p.dump()) p.destroyed();
                }
                outputPayloads.clear();
                recycledPayloads.clear();
                activePayload = null;
            }
        }

        @Override
        public void onDestroyed() {
            //与 PayloadBlockBuild.onDestroyed() 一致
            for (Payload p : outputPayloads) p.destroyed();
            for (Payload p : recycledPayloads) p.destroyed();
            outputPayloads.clear();
            recycledPayloads.clear();
            activePayload = null;
            super.onDestroyed();
        }

        @Override
        public Vec2 getCommandPosition() {
            return commandPos;
        }

        @Override
        public void onCommand(Vec2 target) {
            commandPos = target;
        }
    }

    //endregion

    //region 动态电力消费者

    public static class DynamicConsumePower extends ConsumePower {
        public DynamicConsumePower(float usage) {
            super(usage, 0f, false);
        }

        @Override
        public float requestedPower(Building entity) {
            if (entity instanceof MultiCrafterBuild build) {
                Recipe r = build.getCurrentRecipe();
                return (r != null && r.inputPower > 0 && entity.shouldConsume()) ? r.inputPower : 0f;
            }
            return 0f;
        }

        @Override
        public float efficiency(Building entity) {
            if (entity instanceof MultiCrafterBuild build) {
                Recipe r = build.getCurrentRecipe();
                if (r == null || r.inputPower <= 0) return 1f;
            }
            return entity.power.status;
        }
    }

    //endregion
}
