package momijiLib;

import arc.Core;
import arc.Events;
import arc.graphics.Color;
import arc.scene.Element;
import arc.scene.Group;
import arc.scene.style.Drawable;
import arc.scene.ui.Button;
import arc.scene.ui.Image;
import arc.scene.ui.Label;
import arc.struct.Seq;
import mindustry.Vars;
import mindustry.game.EventType;
import mindustry.gen.Icon;
import mindustry.ui.dialogs.SettingsMenuDialog;
import momijiLib.ui.dialogs.HiddenBlocksDialog;
import momijiLib.ui.dialogs.PlacementOrderDialog;
import momijiLib.ui.fragments.PlacementConfig;
import momijiLib.ui.fragments.PlacementHook;

import java.lang.ref.WeakReference;

/**
 * 全局设置入口.
 * <p>
 * 按启用项位掩码把建造菜单总开关, 高亮开关, 隐藏建筑和自定义排序入口加入设置页.
 * “恢复默认设置”直接删除设置键, 不会触发勾选回调, 所以设置页关闭和 X 端重置后需要同步.
 *
 * @author Momiji142857 (with DeepSeek)
 * @since 2026-12-22
 */
public class LibSettings{
    /** 高亮选中建筑的设置键, 默认开启. */
    public static final String highlightKey = "momiji-lib-highlight-selected";

    /** 设置项位掩码, 新设置项在此追加一位并在 load 中挂接. */
    public static final int
            OPTION_NONE = 0,
            OPTION_HIDDEN_BLOCKS = 1,
            OPTION_PLACEMENT_ORDER = 1 << 1,

    OPTION_ALL = OPTION_HIDDEN_BLOCKS
            | OPTION_PLACEMENT_ORDER;

    /** 已经加入界面的设置项位掩码. */
    private static int appliedSettings;
    /** 共享的设置分类表, null 表示分类还没创建. */
    private static SettingsMenuDialog.SettingsTable table;
    /** 建造菜单相关的公共设置是否已经建立. */
    private static boolean menuBaseInitialized;
    /** 是否检测到 MindustryX, 只用于决定是否挂接 X 端的重置监听. */
    private static boolean xInstalled;
    /** 是否已经注册客户端加载后的同步监听. */
    private static boolean clientLoadHooked;
    /** 是否已经注册内容重载后的缓存失效监听. */
    private static boolean contentCacheHooked;
    /** 复用的隐藏建筑弹窗实例, null 表示还没打开过. */
    private static HiddenBlocksDialog hiddenBlocksDialog;

    /** 当前设置表中需要置灰的行状态. */
    private static final Seq<TintState> tints = new Seq<>();
    /** 最近挂过“恢复默认设置”监听的按钮; 弱引用避免保留旧设置表控件. */
    private static WeakReference<Button> resetHookedButton;

    /** 把尚未处理的启用项加入设置页, 由登记处持有者在客户端 UI 可用时调用. */
    public static void load(int options){
        int added = options & ~appliedSettings;
        xInstalled = MindustryXCompat.isInstalled();

        if(!contentCacheHooked){
            contentCacheHooked = true;
            Events.on(EventType.ContentInitEvent.class, e -> {
                if(hiddenBlocksDialog != null) hiddenBlocksDialog.clearCache();
            });
        }

        if(added == 0){
            LibLoad.testLog(LibSettings.class, "设置项均已处理: @", options);
            return;
        }

        if(table == null){
            Vars.ui.settings.addCategory("@setting.momiji-lib", Icon.settings, t -> table = t);
        }

        // 公共总开关和高亮只在第一次启用隐藏建筑或自定义排序时加入.
        if(!menuBaseInitialized
                && (added & (OPTION_HIDDEN_BLOCKS | OPTION_PLACEMENT_ORDER)) != 0){

            menuBaseInitialized = true;
            if(xInstalled){
                MindustryXCompat.addCategory(table, "build-menu");
            }

            PlacementConfig.load();
            PlacementHook.init();
            Core.settings.defaults(highlightKey, true);

            table.checkPref(PlacementConfig.customBuildMenuKey, false, LibSettings::onBuildMenuToggled);
            table.pref(new HighlightSetting());
            syncHook();
            LibLoad.testLog(LibSettings.class, "初始化公共设置: X = @, 总开关 = @",
                            xInstalled, PlacementConfig.isCustomBuildMenuEnabled());

            if(!clientLoadHooked){
                clientLoadHooked = true;
                Events.on(EventType.ClientLoadEvent.class, e -> Core.app.post(() -> {
                    PlacementHook.init();
                    syncHook();
                    LibLoad.testLog(LibSettings.class, "客户端加载完成: 补同步建造菜单 hook");
                }));
            }
        }

        if((added & OPTION_HIDDEN_BLOCKS) != 0){
            table.pref(new HiddenBlocksSetting());
            appliedSettings |= OPTION_HIDDEN_BLOCKS;
        }
        if((added & OPTION_PLACEMENT_ORDER) != 0){
            table.pref(new PlacementOrderSetting());
            appliedSettings |= OPTION_PLACEMENT_ORDER;
        }

        LibLoad.testLog(LibSettings.class, "加载设置项: 请求 = @, 新增 = @, 已处理 = @",
                        options, added, appliedSettings);
    }

    /** 设置页关闭后由 PlacementHook 调用, 让 hook 跟进“恢复默认设置”删除设置键后的实际值. */
    public static void onSettingsClosed(){
        syncHook();
        LibLoad.testLog(LibSettings.class, "设置页关闭: 总开关 = @",
                        PlacementConfig.isCustomBuildMenuEnabled() ? "开启" : "关闭");
    }

    /** 高亮选中建筑是否开启, 默认开启. */
    public static boolean highlightSelectedEnabled(){
        return Core.settings != null && Core.settings.getBool(highlightKey, true);
    }

    /** 按总开关当前值同步建造菜单 hook. */
    private static void syncHook(){
        PlacementHook.setActive(PlacementConfig.isCustomBuildMenuEnabled());
    }

    /** 总开关勾选回调: 立即同步 hook, 并按新状态刷新置灰子项. */
    private static void onBuildMenuToggled(boolean active){
        LibLoad.testLog(LibSettings.class, "建造菜单总开关: @", active ? "开启" : "关闭");
        PlacementHook.setActive(active);
        refreshTints();
    }

    /** 按总开关的实际值刷新所有已登记设置行的颜色. */
    private static void refreshTints(){
        for(int i = 0; i < tints.size; i++){
            tints.get(i).update();
        }
    }

    /** 添加一个设置按钮, 并登记它的置灰状态. */
    private static void addSettingButton(SettingsMenuDialog.SettingsTable table, String text, Drawable icon, Runnable action){
        var cell = table.button(text, icon, action).width(240f).pad(6);
        tints.add(new TintState(cell.get()));
        cell.row();
    }

    /** 显示隐藏建筑弹窗, 复用同一个实例以保留按钮缓存. */
    private static void showHiddenBlocks(){
        if(hiddenBlocksDialog == null) hiddenBlocksDialog = new HiddenBlocksDialog();
        hiddenBlocksDialog.show();
    }

    /**
     * 给设置表末尾的“恢复默认设置”按钮追加一次点击回调.
     * 原版按钮只删除设置键再 rebuild, X 端的 rebuild 在列表长度不变时不会重建控件,
     * 所以要在原回调执行完后刷新置灰状态并同步 hook.
     * 只在 X 端调用, 原版重置会重建各行, 新的 TintState 在构造时已经按当前值着色.
     */
    private static void attachResetListener(SettingsMenuDialog.SettingsTable table){
        // 重置按钮是在所有 Setting.add() 之后才创建的, 所以等下一帧再取表的最后一个子节点.
        Core.app.post(() -> {
            if(table.getChildren().isEmpty()){
                LibLoad.testLog(LibSettings.class, "跳过 X 重置监听: 设置表为空");
                return;
            }

            Element last = table.getChildren().peek();
            if(!(last instanceof Button button)){
                LibLoad.testLog(LibSettings.class, "跳过 X 重置监听: 表尾不是按钮 (@)",
                                last == null ? "null" : last.getClass().getSimpleName());
                return;
            }
            Button hooked = resetHookedButton == null ? null : resetHookedButton.get();
            if(button == hooked) return;
            resetHookedButton = new WeakReference<>(button);

            button.clicked(() -> Core.app.post(() -> {
                refreshTints();
                syncHook();
                LibLoad.testLog(LibSettings.class, "X 端重置默认设置: 已刷新置灰并同步 hook, 总开关 = @",
                                PlacementConfig.isCustomBuildMenuEnabled() ? "开启" : "关闭");
            }));
        });
    }

    /**
     * 单个设置行的颜色状态.
     * 保存文字和图标的原始颜色, 总开关关闭时改成灰色.
     * 只改颜色, 不设置 disabled, 所以仍然可点击.
     */
    private static class TintState{
        /** 这一行里需要变灰的控件. */
        private final Seq<Element> targets = new Seq<>();
        /** 与 targets 一一对应的原始颜色. */
        private final Seq<Color> originalColors = new Seq<>();
        /** 上一次应用的颜色状态. */
        private boolean lastActive;

        private TintState(Element root){
            collect(root);
            // 先设成相反状态, 让第一次 update() 一定真正应用当前颜色.
            lastActive = !PlacementConfig.isCustomBuildMenuEnabled();
            update();
        }

        /** 递归收集文字和图标, 并保存它们的原始颜色副本. */
        private void collect(Element element){
            if(element instanceof Label || element instanceof Image){
                targets.add(element);
                originalColors.add(element.color.cpy());
            }
            if(element instanceof Group group){
                for(Element child : group.getChildren()){
                    collect(child);
                }
            }
        }

        /** 按总开关当前值恢复原色或置灰, 状态没变化时直接返回. */
        private void update(){
            boolean active = PlacementConfig.isCustomBuildMenuEnabled();
            if(active == lastActive) return;
            lastActive = active;

            for(int i = 0; i < targets.size; i++){
                Element target = targets.get(i);
                Color color = active ? originalColors.get(i) : Color.gray;
                if(target instanceof Label label){
                    label.setColor(color);
                }else if(target instanceof Image image){
                    image.setColor(color);
                }
            }
        }
    }

    /**
     * 建筑高亮开关.
     * 使用原版 CheckSetting 的勾选行布局, 控件加入后再登记颜色状态.
     * 总开关关闭时只把这一行的文字和勾选图标变灰, 不设置 disabled, 所以仍然可以点击, 值也照常保存.
     */
    private static class HighlightSetting extends SettingsMenuDialog.SettingsTable.CheckSetting{
        private HighlightSetting(){
            super(highlightKey, true, null);
        }

        @Override
        public void add(SettingsMenuDialog.SettingsTable table){
            // 这一行是每轮重建里首个带置灰的设置行, 先清掉上一轮控件的颜色状态.
            tints.clear();
            super.add(table);

            // CheckSetting.add 刚把整行勾选控件作为最后一个子节点加进设置表.
            Element box = table.getChildren().peek();
            tints.add(new TintState(box));

            // X 端的重置监听挂在这里, 原版重置会重建控件, 不需要额外挂.
            if(xInstalled) attachResetListener(table);
        }
    }

    /**
     * 隐藏建筑设置项.
     * 设置键作为 Setting.name, 让“恢复默认设置”一并删除隐藏名单键.
     */
    private static class HiddenBlocksSetting extends SettingsMenuDialog.SettingsTable.Setting{
        private HiddenBlocksSetting(){
            super(PlacementConfig.hiddenBlocksKey);
            title = HiddenBlocksDialog.title();
        }

        @Override
        public void add(SettingsMenuDialog.SettingsTable table){
            addSettingButton(table, title, Icon.cancel, LibSettings::showHiddenBlocks);
        }
    }

    /**
     * 自定义排序设置项.
     * 设置键作为 Setting.name, 让“恢复默认设置”一并删除排序名单键.
     */
    private static class PlacementOrderSetting extends SettingsMenuDialog.SettingsTable.Setting{
        private PlacementOrderSetting(){
            super(PlacementConfig.customOrderKey);
            title = PlacementOrderDialog.title();
        }

        @Override
        public void add(SettingsMenuDialog.SettingsTable table){
            addSettingButton(table, title, Icon.list, () -> new PlacementOrderDialog().show());
        }
    }

}
