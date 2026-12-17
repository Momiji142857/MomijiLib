package momijiLib.ui.fragments;

import arc.Core;
import arc.struct.Seq;
import arc.util.Log;
import arc.util.Reflect;
import mindustry.Vars;
import mindustry.ui.fragments.PlacementFragment;
import mindustry.world.Block;

/**
 * 接管原版 PlacementFragment 的建造菜单列表缓存.
 * <p>
 * 原版 {@code getByCategory()} 与 {@code getUnlockedByCategory()} 分别通过
 * {@code returnArray}、{@code returnArray2} 的 {@code Seq.selectFrom()} 生成菜单列表;
 * 把这两个字段换成 {@link PlacementSeq} 后, {@code selectFrom()} 会在原版 predicate
 * 之后再剔除隐藏名单并应用可能的自定义排序, 因此不用复制整个 PlacementFragment.
 * <p>
 * 原版字段是包级私有, 这里用 {@code arc.util.Reflect} 访问. 只替换类型仍为原版
 * {@code Seq.class} 的字段; 关闭功能时恢复原引用. 其他模组若已经替换成自己的 Seq 子类,
 * 本类会放弃接管并记录日志.
 *
 * @author Momiji142857 (with DeepSeek)
 * @see PlacementSeq
 * @see PlacementConfig
 * @since 2026-12-15
 */
public class PlacementHook{
    /** 是否已把 returnArray/returnArray2 替换为带隐藏过滤和自定义排序的列表. */
    private static boolean installed;
    /** 当前被接管的 PlacementFragment. */
    private static PlacementFragment hookedFragment;
    /** 接管前的原版 returnArray, 关闭功能时换回. */
    private static Seq<Block> originalArray;
    /** 接管前的原版 returnArray2, 关闭功能时换回. */
    private static Seq<Block> originalArray2;
    /** 实际挂到 returnArray 上的隐藏过滤/排序列表. */
    private static PlacementSeq installedArray;
    /** 实际挂到 returnArray2 上的隐藏过滤/排序列表. */
    private static PlacementSeq installedArray2;
    /** 同一帧的多次 refresh 只保留一次重建请求. */
    private static boolean rebuildQueued;

    /**
     * 同步开关状态. true 时接管当前 PlacementFragment 的列表缓存, false 时恢复原引用;
     * 重复调用安全, 由设置项回调、设置页重建和 ClientLoadEvent 后的补同步共同调用.
     */
    public static void setActive(boolean active){
        if(Vars.headless || Vars.ui == null || Vars.ui.hudfrag == null) return;

        if(active){
            install();
        }else{
            uninstall();
        }
    }

    /** 隐藏名单变化后请求重建菜单; 未接管时直接返回, 重建请求会合并到下一帧. */
    public static void refresh(){
        if(!installed) return;
        requestRebuild();
    }

    /** 读取原版字段并换成隐藏过滤列表; 不兼容或替换失败时保持未接管状态. */
    private static void install(){
        PlacementFragment fragment = Vars.ui.hudfrag.blockfrag;
        if(fragment == null) return;
        // 已经接管当前 fragment 时无需重复安装; 若 hudfrag 换了实例, 先恢复旧实例.
        if(installed && hookedFragment == fragment) return;

        if(installed){
            restoreFields();
            installed = false;
        }

        Seq<Block> currentArray = getSeqField(fragment, "returnArray");
        Seq<Block> currentArray2 = getSeqField(fragment, "returnArray2");
        // 只接管原版普通 Seq; 其他模组若已挂过自己的 Seq 子类, 就不覆盖.
        if(currentArray == null || currentArray2 == null || currentArray.getClass() != Seq.class || currentArray2.getClass() != Seq.class){
            Log.warn(logMessage("log.momiji-lib.placement-cache-unavailable",
                "Build menu list cache is unavailable; skipping custom build menu features"));
            return;
        }

        originalArray = currentArray;
        originalArray2 = currentArray2;
        PlacementSeq newArray = new PlacementSeq();
        PlacementSeq newArray2 = new PlacementSeq();

        // 第一个字段失败时没有改到第二个; 第二个失败则回滚第一个, 避免半接管.
        if(!setField(fragment, "returnArray", newArray)){
            originalArray = null;
            originalArray2 = null;
            return;
        }
        if(!setField(fragment, "returnArray2", newArray2)){
            setField(fragment, "returnArray", currentArray);
            originalArray = null;
            originalArray2 = null;
            return;
        }

        // 两个字段都替换成功后再记录我方引用, 供 restoreFields() 精确判断.
        installedArray = newArray;
        installedArray2 = newArray2;

        hookedFragment = fragment;
        installed = true;
        requestRebuild();
    }

    /** 恢复原版字段并请求重建菜单. */
    private static void uninstall(){
        if(!installed) return;
        restoreFields();
        installed = false;
        requestRebuild();
    }

    /** 反射读取 Seq 字段; 类型不符或读取失败时返回 null. */
    @SuppressWarnings("unchecked")
    private static Seq<Block> getSeqField(PlacementFragment fragment, String name){
        Object value = getRawField(fragment, name);
        return value instanceof Seq ? (Seq<Block>)value : null;
    }

    /** 反射读取原始字段; 失败时只记录日志并返回 null, 不让异常打断菜单流程. */
    private static Object getRawField(PlacementFragment fragment, String name){
        try{
            return Reflect.get(PlacementFragment.class, fragment, name);
        }catch(RuntimeException e){
            Log.err(logMessage("log.momiji-lib.placement-field-read-failed",
                "Failed to read build menu field: {0}", name), e);
            return null;
        }
    }

    /** 反射写入字段; 失败时记录日志并返回 false, 供 install 回滚或放弃. */
    private static boolean setField(PlacementFragment fragment, String name, Object value){
        try{
            Reflect.set(PlacementFragment.class, fragment, name, value);
            return true;
        }catch(RuntimeException e){
            Log.err(logMessage("log.momiji-lib.placement-field-write-failed",
                "Failed to replace build menu field: {0}", name), e);
            return false;
        }
    }

    /** 读取日志的 bundle 文本; 缺失时用英文兜底, 并手动展开 {0} 形式的参数. */
    private static String logMessage(String key, String fallback, Object... args){
        String message = Core.bundle == null ? fallback : Core.bundle.get(key, fallback);
        for(int i = 0; i < args.length; i++){
            message = message.replace("{" + i + "}", String.valueOf(args[i]));
        }
        return "[MomijiLib] " + message;
    }

    /** 只恢复仍由本类安装的字段, 不覆盖其他模组之后改写的字段; 最后清空所有缓存引用. */
    private static void restoreFields(){
        if(hookedFragment == null) return;

        Object array = getRawField(hookedFragment, "returnArray");
        Object array2 = getRawField(hookedFragment, "returnArray2");
        if(installedArray != null && array == installedArray){
            setField(hookedFragment, "returnArray", originalArray);
        }
        if(installedArray2 != null && array2 == installedArray2){
            setField(hookedFragment, "returnArray2", originalArray2);
        }

        hookedFragment = null;
        originalArray = null;
        originalArray2 = null;
        installedArray = null;
        installedArray2 = null;
    }

    /** 合并同一帧的重建请求, 在下一帧 UI 线程调用 PlacementFragment.rebuild(). */
    private static void requestRebuild(){
        if(rebuildQueued || Vars.ui == null || Vars.ui.hudfrag == null) return;
        rebuildQueued = true;

        Core.app.post(() -> {
            rebuildQueued = false;
            if(Vars.ui != null && Vars.ui.hudfrag != null && Vars.ui.hudfrag.blockfrag != null){
                Vars.ui.hudfrag.blockfrag.rebuild();
            }
        });
    }
}
