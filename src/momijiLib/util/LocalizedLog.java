package momijiLib.util;

import arc.Core;
import arc.util.Log;

/**
 * 本地化日志工具类.
 *
 * @author Momiji142857 (with DeepSeek)
 * @since 2026-12-17
 */
public final class LocalizedLog{
    private LocalizedLog(){
    }

    /** 按 key 从 {@link Core#bundle} 读取日志模板, bundle 为空或 key 不存在时返回 fallback. */
    private static String localize(String key, String fallback){
        return (key == null || Core.bundle == null) ? fallback : Core.bundle.get(key, fallback);
    }

    /** 以 {@link Log.LogLevel#info info} 级别输出带 [tag] 前缀的本地化日志, args 由 {@link Log#log Log} 按顺序替换模板中的 @ 占位符. */
    public static void infoTag(String tag, String key, String fallback, Object... args){
        Log.log(Log.LogLevel.info, "[" + tag + "] " + localize(key, fallback), args);
    }

    /** 以 {@link Log.LogLevel#warn warn} 级别输出带 [tag] 前缀的本地化日志, args 由 {@link Log#log Log} 按顺序替换模板中的 @ 占位符. */
    public static void warnTag(String tag, String key, String fallback, Object... args){
        Log.log(Log.LogLevel.warn, "[" + tag + "] " + localize(key, fallback), args);
    }

    /** 以 {@link Log.LogLevel#err err} 级别输出带 [tag] 前缀的本地化日志, args 由 {@link Log#log Log} 按顺序替换模板中的 @ 占位符. */
    public static void errTag(String tag, String key, String fallback, Object... args){
        Log.log(Log.LogLevel.err, "[" + tag + "] " + localize(key, fallback), args);
    }

    /** 以 {@link Log.LogLevel#info info} 级别输出本地化日志, args 由 {@link Log#log Log} 按顺序替换模板中的 @ 占位符. */
    public static void info(String key, String fallback, Object... args){
        Log.log(Log.LogLevel.info, localize(key, fallback), args);
    }

    /** 以 {@link Log.LogLevel#warn warn} 级别输出本地化日志, args 由 {@link Log#log Log} 按顺序替换模板中的 @ 占位符. */
    public static void warn(String key, String fallback, Object... args){
        Log.log(Log.LogLevel.warn, localize(key, fallback), args);
    }

    /** 以 {@link Log.LogLevel#err err} 级别输出本地化日志, args 由 {@link Log#log Log} 按顺序替换模板中的 @ 占位符. */
    public static void err(String key, String fallback, Object... args){
        Log.log(Log.LogLevel.err, localize(key, fallback), args);
    }
}
