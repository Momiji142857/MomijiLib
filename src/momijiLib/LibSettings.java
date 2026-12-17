package momijiLib;

import arc.Core;
import arc.Events;
import arc.graphics.Color;
import arc.scene.Element;
import arc.scene.Group;
import arc.scene.style.Drawable;
import arc.scene.ui.Image;
import arc.scene.ui.Label;
import arc.util.Log;
import arc.util.Reflect;
import mindustry.Vars;
import mindustry.game.EventType.ClientLoadEvent;
import mindustry.gen.Icon;
import mindustry.ui.dialogs.SettingsMenuDialog.SettingsTable;
import momijiLib.ui.dialogs.HiddenBlocksDialog;
import momijiLib.ui.dialogs.PlacementOrderDialog;
import momijiLib.ui.fragments.PlacementConfig;
import momijiLib.ui.fragments.PlacementGridCompat;
import momijiLib.ui.fragments.PlacementHighlight;
import momijiLib.ui.fragments.PlacementHook;

/**
 * 模组设置入口.
 * <p>
 * 注册建造菜单总开关、建筑高亮开关, 以及隐藏名单和排序入口, 并在设置页重建或恢复默认设置后
 * 重新读取配置. 隐藏名单和排序两个设置项分别用 {@link PlacementConfig#hiddenKey} 和
 * {@link PlacementConfig#orderKey} 作为 {@code Setting.name}, 让原版设置页的“恢复默认设置”
 * 顺带删除这两个键.
 * <p>
 * X 端兼容: X 的设置页补丁给 {@code SettingsTable} 增加了 {@code addCategory(String)}
 * 重载来绘制分类栏, 原版没有这个方法; 这里只在检测到 X 时反射调用.
 *
 * @author Momiji142857 (with DeepSeek)
 * @see PlacementConfig
 * @see PlacementHook
 * @see HiddenBlocksDialog
 * @see PlacementOrderDialog
 * @since 2026-12-15
 */
public class LibSettings{
    /** 自定义建造菜单总开关的设置键. */
    public static final String customBuildMenuKey = "momiji-lib-custom-build-menu";
    /** 游戏界面分类名, X 端会读取 bundle 键 category.[name].name. */
    public static final String gameInterfaceCategory = "momiji-lib-game-interface";
    /** 原版普通设置项的行高; 用于排序设置项与设置页底部按钮之间的留白. */
    private static final float settingRowHeight = 45f;

    /** 把模组设置注册到原版设置页, 需在客户端 UI 就绪后调用. */
    public static void load(){
        if(Vars.ui == null) return;

        // X 端可调建筑选择框行列数; 列数不是 4 时按实际列数修正方向键选择的下标计算.
        PlacementGridCompat.load();
        PlacementConfig.load();
        // 高亮开关使用自定义勾选设置项, 这里补上默认值, 让“恢复默认设置”能恢复为开启.
        Core.settings.defaults(PlacementHighlight.highlightKey, true);

        Vars.ui.settings.addCategory("@setting.momiji-lib", Icon.settings, table -> {
            // X 端的设置页补丁给 SettingsTable 增加了 addCategory(String) 画分类栏;
            // 原版没有此方法. 只在检测到 X 时反射调用, 兼容写法参考 MindustryX 的 features/SettingsV2.kt.
            if(Vars.mods.locateMod("mindustryx") != null){
                try{
                    Reflect.invoke(table, "addCategory", new Object[]{gameInterfaceCategory}, String.class);
                }catch(RuntimeException e){
                    Log.err("[MomijiLib] " + Core.bundle.get("log.momiji-lib.x-category-failed",
                        "Failed to add the MindustryX settings category"), e);
                }
            }

            // 总开关回调只负责同步 hook; 隐藏名单和排序的编辑、重置回填由下面的设置项处理.
            table.checkPref(customBuildMenuKey, false, PlacementHook::setActive);
            table.pref(new HighlightSetting());
            table.pref(new HiddenBlocksSetting());
            table.pref(new PlacementOrderSetting());
        });

        syncHook();
        // 其他模组可能在 init 阶段替换 blockfrag; 客户端加载结束后再同步一次.
        Events.on(ClientLoadEvent.class, e -> Core.app.post(LibSettings::syncHook));
    }

    /** 总开关当前是否开启. */
    private static boolean customBuildMenuEnabled(){
        return Core.settings.getBool(customBuildMenuKey, false);
    }

    /** 按总开关当前值同步建造菜单 hook. */
    private static void syncHook(){
        PlacementHook.setActive(customBuildMenuEnabled());
    }

    /**
     * 建筑高亮开关.
     * 使用原版 CheckSetting 的勾选行布局, 在控件加入后再额外挂上颜色更新:
     * 总开关关闭时只把本行文字和勾选图标变灰, 不设置 disabled, 所以仍可点击、值也照常保存.
     */
    private static class HighlightSetting extends SettingsTable.CheckSetting{
        private HighlightSetting(){
            super(PlacementHighlight.highlightKey, true, null);
        }

        @Override
        public void add(SettingsTable table){
            super.add(table);
            // CheckSetting.add 刚把整行勾选控件作为最后一个子节点加进设置表.
            Element box = table.getChildren().peek();
            // 初值取反, 让第一次 update 一定先应用一次当前颜色.
            boolean[] lastActive = {!customBuildMenuEnabled()};
            box.update(() -> updateTint(box, lastActive));
        }
    }

    /** 添加设置按钮, 并让按钮颜色随总开关状态变化. */
    private static void addSettingButton(SettingsTable table, String text, Drawable icon, Runnable action){
        // 初值取反, 让第一次 update 一定先应用一次当前颜色.
        boolean[] lastActive = {!customBuildMenuEnabled()};
        table.button(text, icon, action)
            .update(button -> updateTint(button, lastActive))
            .width(240f).pad(6).row();
    }

    /** 仅在总开关状态变化时递归改色, 避免每帧遍历控件树. */
    private static void updateTint(Element root, boolean[] lastActive){
        boolean active = customBuildMenuEnabled();
        if(active != lastActive[0]){
            lastActive[0] = active;
            tint(root, active ? Color.white : Color.gray);
        }
    }

    /** 递归设置文字和图标颜色; 只改颜色, 控件仍可点击并保持原有功能. */
    private static void tint(Element element, Color color){
        if(element instanceof Label label){
            label.setColor(color);
        }else if(element instanceof Image image){
            image.setColor(color);
        }

        if(element instanceof Group group){
            for(Element child : group.getChildren()){
                tint(child, color);
            }
        }
    }

    /**
     * 隐藏建筑按钮设置项.
     * 把 hiddenKey 设为 Setting.name 后, 设置页的“恢复默认设置”会一并删除隐藏名单键;
     * 设置项重建时 add() 会补回默认名单并同步总开关, 因此重置后不需要额外回调.
     */
    private static class HiddenBlocksSetting extends SettingsTable.Setting{
        private HiddenBlocksSetting(){
            super(PlacementConfig.hiddenKey);
            title = HiddenBlocksDialog.title();
        }

        @Override
        public void add(SettingsTable table){
            // 设置页重置会直接删键而不回调; 在重建时补回默认名单并同步开关.
            PlacementConfig.reloadHiddenFromSettings();
            syncHook();

            addSettingButton(table, HiddenBlocksDialog.title(), Icon.cancel, () -> {
                HiddenBlocksDialog dialog = new HiddenBlocksDialog();
                dialog.show(PlacementConfig.hiddenBlocks());
            });
        }
    }

    /**
     * 排序设置项.
     * 把 orderKey 设为 Setting.name 后, 设置页的“恢复默认设置”会一并删除排序名单键;
     * 设置项重建时 add() 会重新读取排序名单并同步总开关.
     */
    private static class PlacementOrderSetting extends SettingsTable.Setting{
        private PlacementOrderSetting(){
            super(PlacementConfig.orderKey);
            title = PlacementOrderDialog.title();
        }

        @Override
        public void add(SettingsTable table){
            // 设置页重置会直接删键而不回调; 在重建时重新读取排序数据并同步开关.
            PlacementConfig.reloadOrderFromSettings();
            syncHook();

            addSettingButton(table, PlacementOrderDialog.title(), Icon.list, () -> {
                PlacementOrderDialog dialog = new PlacementOrderDialog();
                dialog.showOrder();
            });
            // 与设置页底部的原版“恢复默认设置”按钮之间留一行普通设置项的高度.
            table.add().height(settingRowHeight).row();
        }
    }
}
