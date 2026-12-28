package momijiLib.ui.fragments;

import arc.Core;
import arc.struct.Seq;
import arc.util.Log;
import arc.util.Reflect;
import mindustry.Vars;
import mindustry.ui.dialogs.SettingsMenuDialog;
import mindustry.ui.fragments.PlacementFragment;
import mindustry.world.Block;
import momijiLib.LibSettings;
import momijiLib.util.LocalizedLog;

import static momijiLib.LibLoad.testLog;

/**
 * 接管原版建造菜单的列表缓存.
 * 启用时用 PlacementSeq 替换原版的两个列表, 关闭时恢复.
 */
public class PlacementHook{
    /** 当前被接管的 PlacementFragment. */
    private static PlacementFragment hookedFragment;
    /** 接管前的原版列表. */
    private static Seq<Block> originalArray, originalArray2;
    /** 本类安装的列表. */
    private static PlacementSeq installedArray, installedArray2;
    /** 是否已经安排过菜单重建. */
    private static boolean rebuildQueued;
    /** 已经挂上关闭监听的设置对话框, 替换 settings 实例后需要重新挂. */
    private static SettingsMenuDialog settingsDialog;

    private PlacementHook(){
    }

    /**
     * 给当前设置对话框挂上关闭监听, 同一个实例只挂一次.
     * 由 LibSettings.load() 和客户端加载后的补同步显式调用, 不依赖类初始化时机.
     */
    public static void init(){
        if(Vars.ui == null || Vars.ui.settings == null || settingsDialog == Vars.ui.settings) return;

        settingsDialog = Vars.ui.settings;
        settingsDialog.hidden(PlacementHook::syncFromSettings);
    }

    /** 根据总开关启用或关闭建造菜单接管. */
    public static void setActive(boolean active){
        if(Vars.headless || Vars.ui == null || Vars.ui.hudfrag == null) return;

        if(active){
            install();
        }else{
            uninstall();
        }
    }

    /** 名单变化后请求重建建造菜单. */
    public static void refresh(){
        if(hookedFragment != null) requestRebuild();
    }

    /**
     * 设置对话框关闭后补做一次同步.
     * 让 PlacementConfig 检查隐藏和排序设置键是否已被“恢复默认设置”删除并重置缓存,
     * 再按实际总开关卸载或安装 hook 并重建菜单.
     */
    public static void syncFromSettings(){
        if(Vars.headless || Core.settings == null) return;

        PlacementConfig.syncWithSettings();
        LibSettings.onSettingsClosed();
    }

    /** 用 PlacementSeq 替换当前原版列表. */
    private static void install(){
        PlacementFragment fragment = Vars.ui.hudfrag.blockfrag;
        if(fragment == null){
            testLog(PlacementHook.class, "跳过接管: 建造菜单实例为空");
            return;
        }

        // 已经接管同一个 fragment, 无需重复安装.
        if(hookedFragment == fragment) return;

        // hudfrag 换了实例, 先恢复旧实例上的字段.
        if(hookedFragment != null){
            testLog(PlacementHook.class, "建造菜单实例已更换, 恢复旧实例的列表");
            restoreFields();
        }

        Seq<Block> first = getSeqField(fragment, "returnArray");
        Seq<Block> second = getSeqField(fragment, "returnArray2");

        // 只接管原版 Seq, 不覆盖其他模组的子类.
        if(first == null || second == null
                || first.getClass() != Seq.class
                || second.getClass() != Seq.class){
            testLog(PlacementHook.class, "跳过接管: returnArray=@, returnArray2=@",
                    first == null ? "null" : first.getClass().getSimpleName(),
                    second == null ? "null" : second.getClass().getSimpleName());
            LocalizedLog.warn(
                    "log.momiji-lib.placement-cache-unavailable",
                    "[MomijiLib] Build menu list cache is unavailable. Custom build menu features are disabled."
            );
            return;
        }

        PlacementSeq newFirst = new PlacementSeq();
        PlacementSeq newSecond = new PlacementSeq();

        // 两个字段都替换成功才算接管成功.
        if(!setField(fragment, "returnArray", newFirst)){
            testLog(PlacementHook.class, "替换 returnArray 失败, 取消接管");
            return;
        }

        if(!setField(fragment, "returnArray2", newSecond)){
            boolean rolledBack = setField(fragment, "returnArray", first);
            testLog(PlacementHook.class, "替换 returnArray2 失败, 回滚 returnArray: @",
                    rolledBack ? "成功" : "失败");
            return;
        }

        hookedFragment = fragment;
        originalArray = first;
        originalArray2 = second;
        installedArray = newFirst;
        installedArray2 = newSecond;

        testLog(PlacementHook.class, "接管建造菜单列表成功");
        requestRebuild();
    }

    /** 恢复原版列表. */
    private static void uninstall(){
        if(hookedFragment == null) return;

        restoreFields();
        requestRebuild();
    }

    /** 只恢复仍由本类持有的字段, 不覆盖其他模组的替换. */
    private static void restoreFields(){
        PlacementFragment fragment = hookedFragment;
        if(fragment == null) return;

        Seq<Block> first = getSeqField(fragment, "returnArray");
        if(first == installedArray){
            boolean restored = setField(fragment, "returnArray", originalArray);
            testLog(PlacementHook.class, "恢复 returnArray: @", restored ? "成功" : "失败");
        }else{
            testLog(PlacementHook.class, "returnArray 不是本类安装的列表, 跳过恢复");
        }

        Seq<Block> second = getSeqField(fragment, "returnArray2");
        if(second == installedArray2){
            boolean restored = setField(fragment, "returnArray2", originalArray2);
            testLog(PlacementHook.class, "恢复 returnArray2: @", restored ? "成功" : "失败");
        }else{
            testLog(PlacementHook.class, "returnArray2 不是本类安装的列表, 跳过恢复");
        }

        hookedFragment = null;
        originalArray = null;
        originalArray2 = null;
        installedArray = null;
        installedArray2 = null;
    }

    /** 反射读取列表字段, 出错或类型不符时返回 null. */
    @SuppressWarnings("unchecked")
    private static Seq<Block> getSeqField(PlacementFragment fragment, String name){
        try{
            Object value = Reflect.get(PlacementFragment.class, fragment, name);
            return value instanceof Seq ? (Seq<Block>)value : null;
        }catch(RuntimeException e){
            reportFieldError(
                    "log.momiji-lib.placement-field-read-failed",
                    "[MomijiLib] Failed to read build menu field '@'.", name, e
            );
            return null;
        }
    }

    /** 反射写入列表字段, 失败时记录错误. */
    private static boolean setField(PlacementFragment fragment, String name, Object value){
        try{
            Reflect.set(PlacementFragment.class, fragment, name, value);
            return true;
        }catch(RuntimeException e){
            reportFieldError(
                    "log.momiji-lib.placement-field-write-failed",
                    "[MomijiLib] Failed to replace build menu field '@'.", name, e
            );
            return false;
        }
    }

    /** 记录字段访问错误, 同时保留异常堆栈. */
    private static void reportFieldError(String key, String fallback, String field, RuntimeException e){
        LocalizedLog.err(key, fallback, field);
        Log.err(e);
    }

    /** 下一帧重建一次菜单, 同一帧不重复排队. */
    private static void requestRebuild(){
        if(rebuildQueued || Vars.ui == null || Vars.ui.hudfrag == null) return;

        rebuildQueued = true;
        testLog(PlacementHook.class, "安排下一帧重建建造菜单");
        Core.app.post(() -> {
            rebuildQueued = false;
            if(Vars.ui != null && Vars.ui.hudfrag != null
                    && Vars.ui.hudfrag.blockfrag != null){
                Vars.ui.hudfrag.blockfrag.rebuild();
            }else{
                testLog(PlacementHook.class, "跳过重建: 建造菜单实例已不存在");
            }
        });
    }
}
