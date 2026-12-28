package momijiLib;

import arc.Events;
import arc.struct.ObjectMap;
import mindustry.game.EventType;
import mindustry.mod.ClassMap;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;

import static momijiLib.LibLoad.testLog;
import static momijiLib.util.LocalizedLog.*;

/**
 * 各 MomijiLib 副本共用的登记处.
 *
 * @author Momiji142857 (with DeepSeek)
 * @since 2026-12-22
 */
public final class LibSharedRegistry{
    /** 共用的登记处持有者在 ClassMap 中的键. */
    private static final String sharedHolderKey = "momiji-lib-internal-registry";
    /** 所有副本请求启用的设置项并集. */
    private static int enabledSettings;
    /** 已认领的功能 -> 认领它的模组内部名. */
    private static final ObjectMap<String, String> claimedFeatures = new ObjectMap<>();
    /** 只在登记处持有者中使用的版本表. */
    private static final ObjectMap<String, Version> versions = new ObjectMap<>();
    /** 是否已经汇总过版本. */
    private static boolean summarized;


    private LibSharedRegistry(){
    }

    /** 取得全进程共享的登记类. */
    private static Class<?> sharedClass(){
        synchronized(ClassMap.class){
            Class<?> existing = ClassMap.classes.get(sharedHolderKey);
            if(existing != null){
                testLog(LibSharedRegistry.class, "复用已有共享登记处");
                return existing;
            }

            ClassMap.classes.put(sharedHolderKey, LibSharedRegistry.class);
            testLog(LibSharedRegistry.class, "创建共享登记处");

            // 注册汇总版本信息的监听器
            Events.on(EventType.ModContentLoadEvent.class, e -> summarize());
            return LibSharedRegistry.class;
        }
    }

    /** 汇总报告版本信息 */
    private static synchronized void summarize(){
        if(summarized) return;
        summarized = true;

        // 找到版本号最高的
        testLog(LibSharedRegistry.class, "开始汇总版本: @ 条记录", versions.size);
        Version highest = null;
        for(var entry : versions){
            if(highest == null || entry.value.compareTo(highest) > 0){
                highest = entry.value;
            }
        }
        if(highest == null){
            warn("log.momiji-lib.no-version-records",
                 "[MomijiLib] No registered MomijiLib versions were found.");
            return;
        }
        testLog(LibSharedRegistry.class, "当前最高版本: @", highest);

        // 根据版本号输出对应日志
        for(var entry : versions){
            Version version = entry.value;
            if(version.compareTo(highest) >= 0) continue;

            if(version.major() < highest.major()){
                err("log.momiji-lib.version-major-behind",
                    "[MomijiLib] @ embeds MomijiLib v@, whose major version is below the highest loaded version v@. It may be seriously incompatible or cause the game to crash. Please update this mod or ask its author to update MomijiLib as soon as possible.",
                    entry.key, version, highest);
            }else if(version.minor() < highest.minor()){
                warn("log.momiji-lib.version-minor-behind",
                     "[MomijiLib] @ embeds MomijiLib v@, whose minor version is below the highest loaded version v@. If you encounter errors or crashes, please update this mod or ask its author to update MomijiLib.",
                     entry.key, version, highest);
            }else{
                info("log.momiji-lib.version-patch-behind",
                     "[MomijiLib] @ embeds MomijiLib v@, whose patch version is below the highest loaded version v@. We recommend updating this mod or asking its author to update MomijiLib.",
                     entry.key, version, highest);
            }
        }
    }

    /** 通过反射调用共享登记方法 */
    private static Object invoke(Class<?> registry, String name, Class<?>[] parameterTypes, Object... args){
        testLog(LibSharedRegistry.class, "反射调用共享方法: @", name);
        try{
            Method method = registry.getMethod(name, parameterTypes);
            return method.invoke(null, args);
        }catch(InvocationTargetException e){
            Throwable cause = e.getCause();
            if(cause instanceof RuntimeException runtime) throw runtime;
            if(cause instanceof Error error) throw error;
            throw new RuntimeException("Failed to invoke shared MomijiLib registry method: " + name, cause);
        }catch(ReflectiveOperationException e){
            throw new RuntimeException("Failed to access shared MomijiLib registry method: " + name, e);
        }
    }


    /** 登记一个模组使用的 MomijiLib 版本. */
    public static void record(String modName, int major, int minor, int patch){
        testLog(LibSharedRegistry.class, "收到版本登记: @ v@.@.@", modName, major, minor, patch);

        Class<?> registry = sharedClass();
        if(registry == LibSharedRegistry.class){
            recordHere(modName, major, minor, patch);
        }else{
            testLog(LibSharedRegistry.class, "转发版本登记到共享登记处");
            invoke(registry, "record",
                   new Class<?>[]{String.class, int.class, int.class, int.class},
                   modName, major, minor, patch);
        }
    }

    /** 模组尚无记录或新版本更高时, 记录它的内部名和版本号. */
    private static synchronized void recordHere(String modName, int major, int minor, int patch){
        Version version = new Version(major, minor, patch);
        Version recorded = versions.get(modName);

        if(recorded == null || recorded.compareTo(version) < 0){
            versions.put(modName, version);
            testLog(LibSharedRegistry.class, "登记版本: @ v@", modName, version);
        }else{
            testLog(LibSharedRegistry.class, "忽略版本登记: @ v@, 已记录 v@", modName, version, recorded);
        }
    }

    /** 尝试认领一个只应执行一次的功能. */
    public static boolean claimFeature(String feature, String modName){
        Class<?> registry = sharedClass();
        if(registry == LibSharedRegistry.class){
            return claimFeatureHere(feature, modName);
        }
        return (Boolean)invoke(registry, "claimFeature",
                               new Class<?>[]{String.class, String.class}, feature, modName);
    }

    private static synchronized boolean claimFeatureHere(String feature, String modName){
        String owner = claimedFeatures.get(feature);
        if(owner != null){
            testLog(LibSharedRegistry.class,
                    "功能 @ 已由 @ 处理, 跳过 @ 的请求", feature, owner, modName);
            return false;
        }

        claimedFeatures.put(feature, modName);
        testLog(LibSharedRegistry.class, "认领功能 @: @", feature, modName);
        return true;
    }

    /** 登记指定模组请求启用的设置项. */
    public static void enableSettings(int options, String modName){
        options = options & LibSettings.OPTION_ALL;
        if(options == 0) return;

        Class<?> registry = sharedClass();
        if(registry == LibSharedRegistry.class){
            enableSettingsHere(options, modName);
        }else{
            invoke(registry, "enableSettings",
                   new Class<?>[]{int.class, String.class}, options, modName);
        }
    }

    private static synchronized void enableSettingsHere(int options, String modName){
        int before = enabledSettings;
        enabledSettings |= options;
        testLog(LibSharedRegistry.class,
                "模组 @ 启用设置项 @, 并集 @ -> @", modName, options, before, enabledSettings);
    }

    /** 由登记处持有者把新启用的设置项加入界面. */
    public static synchronized void syncSettings(){
        Class<?> registry = sharedClass();
        if(registry == LibSharedRegistry.class){
            LibSettings.load(enabledSettings);
        }else{
            invoke(registry, "syncSettings", new Class<?>[0]);
        }
    }


    /** 三位版本号. */
    private static final class Version implements Comparable<Version>{
        private final int major, minor, patch;

        private Version(int major, int minor, int patch){
            this.major = major;
            this.minor = minor;
            this.patch = patch;
        }

        private int major(){
            return major;
        }

        private int minor(){
            return minor;
        }

        private int patch(){
            return patch;
        }

        @Override
        public int compareTo(Version other){
            if(major != other.major) return Integer.compare(major, other.major);
            if(minor != other.minor) return Integer.compare(minor, other.minor);
            return Integer.compare(patch, other.patch);
        }

        @Override
        public String toString(){
            return major + "." + minor + "." + patch;
        }
    }


    /** 取得所有副本请求启用的设置项并集. */
    public static int getEnabledSettings(){
        Class<?> registry = sharedClass();
        if(registry == LibSharedRegistry.class){
            return getEnabledSettingsHere();
        }
        return (Integer)invoke(registry, "getEnabledSettings", new Class<?>[0]);
    }

    private static synchronized int getEnabledSettingsHere(){
        return enabledSettings;
    }
}
