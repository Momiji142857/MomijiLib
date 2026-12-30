package momijiLib;

import arc.Events;
import arc.util.Log;
import mindustry.Vars;
import mindustry.game.EventType;
import mindustry.mod.ClassMap;
import mindustry.mod.Mod;
import mindustry.mod.Mods;
import momijiLib.entities.part.TubePart;
import momijiLib.test.TestBlocks;
import momijiLib.test.TestUnitType;
import momijiLib.type.weapons.StatefulWeapon;
import momijiLib.type.world.blocks.defense.SquareOverdriveProjector;
import momijiLib.type.world.blocks.distribution.BatchDumpBridge;
import momijiLib.type.world.blocks.distribution.ItemLiquidJunction;
import momijiLib.type.world.blocks.production.LinkedBeamDrill;
import momijiLib.type.world.blocks.production.LinkedDrill;
import momijiLib.type.world.blocks.production.MultiCrafter;
import momijiLib.type.world.blocks.production.OmniCrafter;
import momijiLib.type.world.blocks.storage.LinkedBlock;
import momijiLib.type.world.blocks.storage.SharedStorage;
import momijiLib.util.LocalizedLog;

/**
 * MomijiLib 加载.
 * <p>
 *
 * @author Momiji142857 (with DeepSeek)
 * @since 2026-12-17
 */
public class LibLoad extends Mod{
    /** MomijiLib 自身版本, 不读取模组的 mod.json 版本. */
    public static final int versionMajor = 2,
            versionMinor = 0,
            versionPatch = 0;

    /** 使用库的模组的登记信息. */
    private static Mods.LoadedMod mod;
    /** 当前副本所属模组的内部名. */
    private static String modName;
    /** 是否启用测试内容和测试日志. */
    private static boolean test = false;
    /** 当前副本请求启用的设置项位掩码, 默认全部关闭. */
    private static int settingsOptions = LibSettings.OPTION_NONE;

    @Override
    public void loadContent(){
        loadContent(this);
    }

    public static void loadContent(Mod owner){
        mod = getMod(owner);
        if(mod == null) return;
        modName = mod.name;
        testLog(LibLoad.class, "模组获取成功");

        LibSharedRegistry.record(modName, versionMajor, versionMinor, versionPatch);
        LibSharedRegistry.enableSettings(settingsOptions, modName);

        registerTypes(
                TubePart.class,
                StatefulWeapon.class,
                SquareOverdriveProjector.class,
                BatchDumpBridge.class,
                ItemLiquidJunction.class,
                LinkedBeamDrill.class,
                LinkedDrill.class,
                MultiCrafter.class,
                OmniCrafter.class,
                LinkedBlock.class,
                SharedStorage.class
        );

        Events.on(EventType.WorldLoadEvent.class, e -> TubePart.clearAll());
        Events.on(EventType.ResetEvent.class, e -> TubePart.clearAll());

        if(test){
            TestBlocks.load();
            TestUnitType.load();
        }
    }

    @Override
    public void init(){
        init(this);
    }

    public static void init(Mod owner){
        // 仅在客户端内运行
        if(!Vars.headless && Vars.ui != null){
            LibSharedRegistry.syncSettings();
        }

        LocalizedLog.info("log.momiji-lib.initialized", "[@, MomijiLib v@] Initialized.", modName, version());
    }

    /** 根据 owner 反查出模组登记信息. */
    public static Mods.LoadedMod getMod(Mod owner){
        if(owner == null){
            LocalizedLog.err("log.momiji-lib.mod-owner-null",
                             "[MomijiLib] Failed to get the mod: owner is null. stopping loading.");
            return null;
        }

        Mods.LoadedMod mod = Vars.mods.getMod(owner.getClass());
        if(mod == null){
            LocalizedLog.err("log.momiji-lib.mod-not-found",
                             "[MomijiLib] Failed to get the mod: no loaded mod found for @. stopping loading.",
                             owner.getClass().getName());
            return null;
        }
        return mod;
    }

    /** 当前 MomijiLib 版本的可读文本. */
    public static String version(){
        return versionMajor + "." + versionMinor + "." + versionPatch;
    }

    public static String addModName(String name){
        return modName + name;
    }

    /** 注册类 type */
    public static void registerTypes(Class<?>... types){
        if(modName == null) return;

        for(Class<?> type : types){
            ClassMap.classes.put(type.getSimpleName() + "-" + modName, type);
        }
    }

    /**
     * 测试模式下输出日志, 不使用 bundle 本地化.
     *
     * @param source 调用类
     * @param message 日志内容
     * @param args 模板参数
     */
    public static void testLog(Class<?> source, String message, Object... args){
        if(test){
            Log.info("[" + modName + " MomijiLib " + source.getSimpleName() + "] " + message, args);
        }
    }

    public static Mods.LoadedMod getMod(){
        return mod;
    }

    public static String getModName(){
        return modName;
    }

    public static boolean isTest(){
        return test;
    }

    public static void setTest(boolean enabled){
        test = enabled;
    }

    public static int getSettingsOptions(){
        return settingsOptions;
    }

    /** 设置当前副本要启用的设置项; 无效位会被忽略, 设置需在调用 loadContent 前完成. */
    public static void setSettingsOptions(int options){
        settingsOptions = options & LibSettings.OPTION_ALL;
    }
}
