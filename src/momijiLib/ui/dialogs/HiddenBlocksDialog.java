package momijiLib.ui.dialogs;

import arc.Core;
import arc.graphics.Color;
import arc.scene.Element;
import arc.scene.style.Drawable;
import arc.scene.ui.Dialog;
import arc.scene.ui.ImageButton;
import arc.scene.ui.Label;
import arc.scene.ui.Tooltip;
import arc.scene.ui.layout.Scl;
import arc.scene.ui.layout.Table;
import arc.struct.ObjectMap;
import arc.struct.ObjectSet;
import arc.struct.Seq;
import arc.util.Align;
import mindustry.Vars;
import mindustry.gen.Icon;
import mindustry.graphics.Pal;
import mindustry.type.Category;
import mindustry.ui.Styles;
import mindustry.ui.dialogs.BaseDialog;
import mindustry.world.Block;
import momijiLib.LibLoad;
import momijiLib.LibSettings;
import momijiLib.ui.Highlighter;
import momijiLib.ui.fragments.PlacementConfig;
import momijiLib.ui.fragments.PlacementHook;

import static mindustry.Vars.ui;

/**
 * 强制隐藏建筑名单的编辑界面.
 * <p>
 * 左栏为已隐藏建筑, 右栏为未隐藏建筑; 点击建筑在两栏之间移动.
 * 搜索和分类筛选只影响显示.
 * 编辑只修改工作副本, 关闭时保存并请求重建建造菜单.
 *
 * @author Momiji142857 (with DeepSeek)
 * @since 2026-12-25
 */
public class HiddenBlocksDialog extends BaseDialog{
    /** 对话框文本 key 的公共前缀及派生 key. */
    private static final String
            keyPrefix = "momiji-lib-hidden-blocks",
            hiddenHeaderKey = keyPrefix + ".hidden",
            shownHeaderKey = keyPrefix + ".shown",
            shownAllKey = keyPrefix + ".shown-all",
            hideAllKey = keyPrefix + ".hide-all",
            restoreDefaultKey = keyPrefix + ".restore-default",
            restoreDefaultTooltipKey = restoreDefaultKey + ".tooltip";

    /** 建筑图标按钮边长. */
    private static final float buttonSize = 50f;
    /** 按钮内图标边长. */
    private static final float iconSize = 32f;

    /** 正在编辑的工作副本. */
    private final ObjectSet<Block> hiddenBlocks = new ObjectSet<>();
    /** 是否有待保存的修改. */
    private boolean dirty;

    /** 当前搜索词, 已转小写并压缩空白. */
    private String searchText = "";
    /** 当前分类, null 表示全部. */
    private Category selectedCategory;
    /** 小写搜索文本缓存. */
    private final ObjectMap<Block, String> searchTextCache = new ObjectMap<>();
    /** 当前筛选出的已隐藏方块. */
    private final Seq<Block> hiddenMatches = new Seq<>();
    /** 当前筛选出的未隐藏方块. */
    private final Seq<Block> shownMatches = new Seq<>();
    /** 两侧是否各有可批量移动的筛选结果. */
    private boolean hasHiddenMatches, hasShownMatches;

    /** 按方块复用的图标按钮. */
    private final ObjectMap<Block, ImageButton> blockButtons = new ObjectMap<>();
    /** 两栏的网格表格. */
    private Table hiddenTable, shownTable;
    /** 上次构建时的单栏列数. */
    private int lastPaneColumns = -1;
    /** 上次构建时是否竖屏. */
    private boolean lastPortrait;

    /** 高亮当前建造菜单选中的建筑, 以及各状态下的带框背景. */
    private final Highlighter<Block> highlighter = new Highlighter<>();
    private final Drawable highlightedUp = highlighter.border(null);
    private final Drawable highlightedOver = highlighter.border(Styles.clearNonei.over);
    private final Drawable highlightedDown = highlighter.border(Styles.clearNonei.down);

    /** 全弹窗共享的方块名称提示. */
    private final BlockTooltip blockTooltip = new BlockTooltip();

    /** 建立对话框并注册关闭, 显示和尺寸变化回调. */
    public HiddenBlocksDialog(){
        super(title());
        addCloseButton();

        buttons.button(Core.bundle.get(restoreDefaultKey, "Restore Defaults"), Icon.refresh, this::restoreDefaults)
               .size(210f, 64f)
               .tooltip(Core.bundle.get(restoreDefaultTooltipKey,
                                        "Restores the default hidden state for the selected category.\n" +
                                                "With no category selected, restores it for all categories."), true);

        hidden(this::commitChanges);
        hidden(this::hideTooltip);

        shown(this::build);
        resized(this::rebuildOnResize);
    }

    /** 设置按钮和对话框共用的标题. */
    public static String title(){
        return Core.bundle.get(keyPrefix, "Hidden Blocks");
    }

    /** 从当前配置取得工作副本, 再显示对话框. */
    @Override
    public Dialog show(){
        hiddenBlocks.clear();
        hiddenBlocks.addAll(PlacementConfig.getHiddenBlocks());

        searchText = "";
        selectedCategory = null;
        hiddenMatches.clear();
        shownMatches.clear();
        searchTextCache.clear();
        hasHiddenMatches = hasShownMatches = false;

        // 只取打开时的建造菜单选择, 不作为每帧更新的目标.
        highlighter.clear();
        if(LibSettings.highlightSelectedEnabled() && Vars.control != null && Vars.control.input != null
                && Vars.control.input.block != null){
            highlighter.set(Vars.control.input.block);
        }
        dirty = false;
        LibLoad.testLog(HiddenBlocksDialog.class, "打开: 隐藏 @ 个", hiddenBlocks.size);
        return super.show();
    }

    /** 有修改时保存名单并请求重建建造菜单. */
    private void commitChanges(){
        if(!dirty) return;

        PlacementConfig.saveHiddenBlocks(hiddenBlocks);
        LibLoad.testLog(HiddenBlocksDialog.class, "保存隐藏名单: @ 个方块", hiddenBlocks.size);
        dirty = false;
        PlacementHook.refresh();
    }

    /** 内容重载后清空按钮和搜索缓存, 丢弃旧方块引用. */
    public void clearCache(){
        blockButtons.clear();
        searchTextCache.clear();
        blockTooltip.reset();
        if(!isShown()){
            hiddenBlocks.clear();
            hiddenMatches.clear();
            shownMatches.clear();
            hasHiddenMatches = hasShownMatches = false;
            hiddenTable = null;
            shownTable = null;
            cont.clear();
        }
    }

    /** 关闭时收起共享提示, 避免容器残留在场景中. */
    private void hideTooltip(){
        blockTooltip.hide();
    }

    /** 隐藏面板单栏可容纳的列数. */
    public static int paneColumns(){
        if(Core.graphics.isPortrait()){
            return Math.max(4, (int)((Core.graphics.getWidth() / Scl.scl() - 100f) / buttonSize));
        }
        return Math.max(4, (int)((Core.graphics.getWidth() / Scl.scl() - 300f) / buttonSize / 2));
    }

    /** 单栏的未缩放宽度. */
    public static float paneWidth(){
        return paneColumns() * buttonSize;
    }

    /** 只在单栏列数或横竖屏状态变化时重建, 避免窗口缩放时整表重建. */
    private void rebuildOnResize(){
        int columns = paneColumns();
        boolean portrait = Core.graphics.isPortrait();
        if(columns == lastPaneColumns && portrait == lastPortrait) return;
        build();
    }

    /** 重建对话框内容. */
    private void build(){
        lastPaneColumns = paneColumns();
        lastPortrait = Core.graphics.isPortrait();
        cont.clear();

        var filters = cont.table(t -> {
            t.table(s -> {
                s.add("@search").padRight(10);
                var field = s.field(searchText, value -> {
                    searchText = PlacementDialogUtils.normalizeSearch(value);
                    refilterTables();
                }).get();
                s.button(Icon.cancel, Styles.emptyi, () -> {
                    searchText = "";
                    field.setText("");
                    refilterTables();
                }).padLeft(10f).size(35f);
            });

            t.row();
            t.table(c -> {
                c.marginTop(8f);
                c.defaults().marginRight(4f);
                for(Category category : Category.values()){
                    c.button(ui.getIcon(category.name()), Styles.squareTogglei, () -> {
                        selectedCategory = selectedCategory == category ? null : category;
                        refilterTables();
                    }).size(45f).update(i -> i.setChecked(selectedCategory == category)).padLeft(4f);
                }
                c.add("").padRight(4f);
            }).center();
        });

        cont.row();
        // 横屏时两栏并排, 筛选区横跨两栏.
        if(!Core.graphics.isPortrait()) filters.colspan(2);

        // 原版禁用内容栏使用的标题颜色.
        var hiddenColor = Color.valueOf("f25555");

        cont.table(left -> {
            left.add(Core.bundle.get(hiddenHeaderKey, "Hidden"))
                .color(hiddenColor).padBottom(-1).top().row();
            left.image().color(hiddenColor).height(3f).padBottom(5f).fillX().expandX().top().row();
            left.pane(table -> hiddenTable = table).fill().expand().row();
            left.button(Core.bundle.get(shownAllKey, "Show All"), Icon.add, this::showAll)
                .disabled(button -> !hasHiddenMatches).padTop(10f).bottom().fillX();
        }).fill().expandY().uniform();

        if(Core.graphics.isPortrait()) cont.row();

        var shownPanel = cont.table(right -> {
            right.add(Core.bundle.get(shownHeaderKey, "Shown"))
                 .color(Pal.accent).padBottom(-1).top().row();
            right.image().color(Pal.accent).height(3f).padBottom(5f).fillX().expandX().top().row();
            right.pane(table -> shownTable = table).fill().expand().row();
            right.button(Core.bundle.get(hideAllKey, "Hide All"), Icon.add, this::hideAll)
                 .disabled(button -> !hasShownMatches).padTop(10f).bottom().fillX();
        }).fill().expandY().uniform();

        if(Core.graphics.isPortrait()){
            shownPanel.padTop(10f);
        }else{
            shownPanel.padLeft(10f);
        }

        // 两栏表格已经创建, 填充当前筛选结果.
        refilterTables();
    }

    /** 清空旧摆放, 把一份方块列表放入指定网格. */
    private void rebuildTable(Table table, Seq<? extends Block> blocks){
        table.clear();
        table.left();

        int cols = paneColumns();
        int i = 0;
        for(Block block : blocks){
            addBlockButton(table, block);
            if(++i % cols == 0) table.row();
        }

        if(i == 0){
            table.add("@empty")
                 .width(buttonSize * cols)
                 .padBottom(5f)
                 .get().setAlignment(Align.center);
        }
    }

    /** 取得或创建方块按钮, 更新高亮样式并加入表格. */
    private void addBlockButton(Table table, Block block){
        ImageButton button = blockButtons.get(block);
        boolean created = button == null;

        // 外观和点击监听只在首次创建时设置.
        if(created){
            button = PlacementDialogUtils.createBlockButton(block, iconSize);
            button.clicked(() -> setHidden(block, !hiddenBlocks.contains(block)));
            button.userObject = block;
            button.addListener(blockTooltip);
            blockButtons.put(block, button);
        }else if(button.parent != null){
            button.remove();
        }

        // 按钮会跨筛选和两栏复用, 每次都要重新选择三个状态的背景.
        if(highlighter.contains(block)){
            PlacementDialogUtils.setBlockBackground(button, highlightedUp, highlightedOver, highlightedDown);
        }else{
            PlacementDialogUtils.setBlockBackground(button, Styles.clearNonei.up, Styles.clearNonei.over, Styles.clearNonei.down);
        }

        table.add(button).size(buttonSize);
    }

    /** 是否同时符合当前搜索词和分类. */
    private boolean matches(Block block){
        if(selectedCategory != null && block.category != selectedCategory) return false;
        return PlacementDialogUtils.matchesSearch(searchTextCache, block, searchText);
    }

    /** 按当前搜索和分类重新生成两栏工作列表. */
    private void refilterTables(){
        hiddenMatches.clear();
        shownMatches.clear();

        for(Block block : Vars.content.blocks()){
            if(!matches(block)) continue;
            if(hiddenBlocks.contains(block)){
                hiddenMatches.add(block);
            }else{
                shownMatches.add(block);
            }
        }

        hasHiddenMatches = !hiddenMatches.isEmpty();
        hasShownMatches = !shownMatches.isEmpty();

        rebuildTable(hiddenTable, hiddenMatches);
        rebuildTable(shownTable, shownMatches);
    }

    /** 设置一个方块是否隐藏, 只修改工作副本. */
    private void setHidden(Block block, boolean hide){
        boolean changed = hide ? hiddenBlocks.add(block) : hiddenBlocks.remove(block);
        if(!changed) return;

        dirty = true;
        refilterTables();
    }

    /** 把左侧当前筛选出的隐藏方块全部移回显示栏. */
    private void showAll(){
        boolean changed = false;
        for(int i = 0; i < hiddenMatches.size; i++){
            changed |= hiddenBlocks.remove(hiddenMatches.get(i));
        }

        if(!changed) return;
        dirty = true;
        LibLoad.testLog(HiddenBlocksDialog.class, "全部显示: 剩余隐藏 @ 个", hiddenBlocks.size);
        refilterTables();
    }

    /** 把右侧当前筛选出的未隐藏方块全部加入隐藏名单. */
    private void hideAll(){
        int before = hiddenBlocks.size;
        hiddenBlocks.addAll(shownMatches);

        if(hiddenBlocks.size == before) return;
        dirty = true;
        LibLoad.testLog(HiddenBlocksDialog.class, "全部隐藏: 新增 @ 个, 共 @ 个",
                hiddenBlocks.size - before, hiddenBlocks.size);
        refilterTables();
    }

    /** 把所选分类, 或全部内容, 恢复为默认隐藏状态. */
    private void restoreDefaults(){
        boolean changed = false;

        for(Block block : Vars.content.blocks()){
            if(selectedCategory != null && block.category != selectedCategory) continue;

            if(PlacementConfig.isDefaultHidden(block)){
                changed |= hiddenBlocks.add(block);
            }else{
                changed |= hiddenBlocks.remove(block);
            }
        }

        if(changed){
            dirty = true;
            LibLoad.testLog(HiddenBlocksDialog.class, "恢复默认: 分类 = @, 隐藏 @ 个",
                    selectedCategory == null ? "全部" : selectedCategory, hiddenBlocks.size);
            refilterTables();
        }
    }

    /** 共享的方块名称提示, 按悬停或按下的按钮更新文字. */
    private static class BlockTooltip extends Tooltip{
        private final Label label;

        private BlockTooltip(){
            super(t -> t.add(""));
            allowMobile = true;
            label = (Label)container.getChildren().first();
        }

        @Override
        public void show(Element element, float x, float y){
            if(element.userObject instanceof Block block){
                label.setText(PlacementDialogUtils.displayName(block));
            }
            super.show(element, x, y);
        }

        /** 收起提示并断开对最后悬停按钮的引用. */
        void reset(){
            hide();
            targetActor = null;
        }
    }
}
