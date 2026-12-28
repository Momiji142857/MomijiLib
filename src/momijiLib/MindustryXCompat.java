package momijiLib;

import mindustry.Vars;
import mindustry.ui.dialogs.SettingsMenuDialog;

import java.lang.reflect.Method;

/**
 * MindustryX 兼容辅助类.
 * <p>
 * 集中处理对 X 端的检测和反射访问: 判断是否安装 X, 读取建造选择栏列数,
 * 在 X 设置表中插入分类标题. 未安装 X 或当前版本不支持时安全回退.
 *
 * @author Momiji142857 (with DeepSeek)
 * @since 2026-12-27
 */
public class MindustryXCompat{
    /** X 端建造选择栏的列数设置对象. */
    private static Object placementWidthSetting;
    /** 列数设置对象公开的 get 方法. */
    private static Method placementWidthGet;
    /** 是否已经尝试过解析列数设置, 失败后也保持 true. */
    private static boolean placementWidthResolved;

    private MindustryXCompat(){
    }

    /** 当前是否加载了 MindustryX. */
    public static boolean isInstalled(){
        return Vars.mods != null && Vars.mods.locateMod("mindustryx") != null;
    }

    /**
     * 反射调用 X 端 SettingsMenuDialog.SettingsTable.addCategory(String) 添加分类标题行.
     * 未安装 X 或调用失败时返回 false.
     */
    public static boolean addCategory(SettingsMenuDialog.SettingsTable table, String category){
        if(!isInstalled() || table == null || category == null || category.isEmpty()) return false;

        try{
            Method method = table.getClass().getMethod("addCategory", String.class);
            method.invoke(table, category);
            LibLoad.testLog(MindustryXCompat.class, "添加 X 设置分类: @", category);
            return true;
        }catch(ReflectiveOperationException | LinkageError | RuntimeException e){
            LibLoad.testLog(MindustryXCompat.class, "添加 X 设置分类失败: @, @", category, e);
            return false;
        }
    }

    /**
     * 取得建造选择栏的列数, 未安装 X 或读取失败时返回 fallback.
     * 首次解析失败后不再重试.
     */
    public static int placementColumns(int fallback){
        if(!isInstalled()) return fallback;

        try{
            if(!placementWidthResolved){
                placementWidthResolved = true;
                Object setting = Class.forName("mindustryX.VarsX").getField("itemSelectionWidth").get(null);
                Method get = setting.getClass().getMethod("get");
                placementWidthSetting = setting;
                placementWidthGet = get;
            }
            if(placementWidthGet == null) return fallback;

            Object value = placementWidthGet.invoke(placementWidthSetting);
            if(value instanceof Number number){
                int columns = number.intValue();
                return columns > 0 ? columns : fallback;
            }
        }catch(ReflectiveOperationException | LinkageError | RuntimeException e){
            placementWidthSetting = null;
            placementWidthGet = null;
            LibLoad.testLog(MindustryXCompat.class, "读取 X 建筑选择栏列数失败: @, 回退 @", e, fallback);
        }
        return fallback;
    }
}
