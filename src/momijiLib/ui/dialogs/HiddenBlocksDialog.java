package momijiLib.ui.dialogs;

import arc.Core;
import arc.scene.style.TextureRegionDrawable;
import arc.scene.ui.ImageButton;
import arc.scene.ui.layout.Scl;
import arc.scene.ui.layout.Table;
import arc.struct.ObjectSet;
import arc.struct.Seq;
import arc.util.Align;
import mindustry.gen.Icon;
import mindustry.gen.Tex;
import mindustry.graphics.Pal;
import mindustry.type.Category;
import mindustry.ui.Styles;
import mindustry.ui.dialogs.BaseDialog;
import mindustry.world.Block;
import momijiLib.ui.fragments.PlacementConfig;
import momijiLib.ui.fragments.PlacementHighlight;
import momijiLib.ui.fragments.PlacementHook;

import static mindustry.Vars.*;

/**
 * 强制隐藏建筑名单的两栏编辑界面: 左栏已隐藏, 右栏默认显示, 点击建筑在左右栏间移动.
 * <p>
 * 搜索/分类区域、两栏容器和网格按钮布局参考原版
 * {@code mindustry.editor.BannedContentDialog}; 数据源从 {@code Rules.bannedBlocks}
 * 改为本模组的隐藏名单, 并且只在关闭时提交修改 (时机参考原版 {@code PausedDialog} 的
 * {@code rulesDialog.hidden} 回调).
 * <p>
 * 对话框内部只修改工作副本, 不直接写设置; 关闭时如果 {@code dirty} 才调用
 * {@link PlacementConfig#setHiddenBlocks} 并刷新菜单. 批量按钮只作用于当前搜索/分类的筛选结果,
 * 这一语义参考原版 BannedContentDialog 的批量添加按钮.
 *
 * @author Momiji142857 (with DeepSeek)
 * @see mindustry.editor.BannedContentDialog
 * @see PlacementConfig
 * @see PlacementHook
 * @since 2026-12-15
 */
public class HiddenBlocksDialog extends BaseDialog{
    /** 网格按钮边长; 排序面板也按它复用单栏宽度. */
    private static final float buttonSize = 50f;

    // 与 assets/bundles 中 momiji-lib-hidden-blocks.* key 对应.
    public static final String titleKey = "momiji-lib-hidden-blocks";
    public static final String hiddenHeaderKey = titleKey + ".hidden";
    public static final String shownHeaderKey = titleKey + ".shown";
    public static final String shownAllKey = titleKey + ".shown-all";
    public static final String hideAllKey = titleKey + ".hide-all";
    public static final String restoreDefaultKey = titleKey + ".restore-default";
    public static final String restoreDefaultTooltipKey = restoreDefaultKey + ".tooltip";

    /** 工作副本; 打开时从配置复制, 关闭时按 dirty 决定是否写回. */
    private final ObjectSet<Block> contentSet = new ObjectSet<>();
    /** 左栏（已隐藏）和右栏（默认显示）的网格表格; build() 创建后交给 scroll pane. */
    private Table selectedTable;
    private Table deselectedTable;
    /** 搜索词, 已转小写并压缩空白. */
    private String contentSearch = "";
    /** 当前分类筛选; null 表示不过滤. */
    private Category selectedCategory;
    /** 当前选中或最近悬停的建筑; 用于图标高亮. */
    private Block highlightedBlock;
    /** 当前搜索/分类筛选后的方块, 两栏共用. */
    private Seq<Block> filteredContent = new Seq<>();
    /** 工作副本是否有待提交的修改. */
    private boolean dirty;
    /** 筛选结果里是否分别存在已隐藏/默认显示方块, 控制两个批量按钮的可用状态. */
    private boolean hasHiddenFiltered;
    private boolean hasShownFiltered;

    public HiddenBlocksDialog(){
        super(title());
        addCloseButton();
        // 恢复默认与底部“返回”同尺寸, 放在“返回”右边;
        // 悬停文案静态说明范围: 选了分类只恢复该分类, 没选分类恢复全部.
        buttons.button(Core.bundle.get(restoreDefaultKey, "Restore Defaults"), Icon.refresh, this::restoreDefaults)
            .size(210f, 64f)
            .tooltip(Core.bundle.get(restoreDefaultTooltipKey, """
                    With a category selected, restores the default hiding for that category.
                    With no category selected, restores the default hiding for all categories."""), true);
        // 点击只改工作副本; 关闭或返回时才统一提交.
        hidden(this::commitChanges);
        shown(this::build);
        resized(this::build);
    }

    /** 设置按钮和对话框标题共用的本地化文案. */
    public static String title(){
        return Core.bundle.get(titleKey, "Force Hide Blocks");
    }

    /**
     * 当前屏幕/缩放下隐藏面板单栏可容纳的列数.
     * 与 {@link #buttonSize} 配合可得到单栏的未缩放宽度.
     */
    public static int paneColumns(){
        if(Core.graphics.isPortrait()){
            return Math.max(4, (int)((Core.graphics.getWidth() / Scl.scl() - 100f) / buttonSize));
        }
        return Math.max(4, (int)((Core.graphics.getWidth() / Scl.scl() - 300f) / buttonSize / 2));
    }

    /** 隐藏面板单栏的未缩放宽度; 排序面板用它保持一致. */
    public static float paneWidth(){
        return paneColumns() * buttonSize;
    }

    /** 用配置快照打开对话框; 之后的编辑只作用于工作副本. */
    public void show(ObjectSet<Block> contentSet){
        this.contentSet.clear();
        this.contentSet.addAll(contentSet);
        highlightedBlock = PlacementHighlight.highlightedBlock();
        if(highlightedBlock != null){
            // 目标所在分类自动成为当前分类.
            selectedCategory = highlightedBlock.category;
        }
        dirty = false;
        show();
    }

    /** 重建整个对话框布局; 搜索/分类与两栏网格结构参考原版 BannedContentDialog. */
    private void build(){
        cont.clear();
        selectedTable = new Table();
        deselectedTable = new Table();

        var cell = cont.table(t -> {
            t.table(s -> {
                s.label(() -> "@search").padRight(10);
                var field = s.field(contentSearch, value -> {
                    contentSearch = value.trim().replaceAll(" +", " ").toLowerCase();
                    refilterTables();
                }).get();
                s.button(Icon.cancel, Styles.emptyi, () -> {
                    contentSearch = "";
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
        if(!Core.graphics.isPortrait()) cell.colspan(2);

        cont.table(table -> {
            table.add(Core.bundle.get(hiddenHeaderKey, "Hidden")).color(Pal.accent).padBottom(-1).top().row();
            table.image().color(Pal.accent).height(3f).padBottom(5f).fillX().expandX().top().row();
            table.pane(table2 -> selectedTable = table2).fill().expand().row();
            table.button(Core.bundle.get(shownAllKey, "Show All"), Icon.add, this::showAll)
                .disabled(button -> !hasHiddenFiltered).padTop(10f).bottom().fillX();
        }).fill().expandY().uniform();

        if(Core.graphics.isPortrait()) cont.row();

        var cell2 = cont.table(table -> {
            table.add(Core.bundle.get(shownHeaderKey, "Shown by Default")).color(Pal.accent).padBottom(-1).top().row();
            table.image().color(Pal.accent).height(3f).padBottom(5f).fillX().expandX().top().row();
            table.pane(table2 -> deselectedTable = table2).fill().expand().row();
            table.button(Core.bundle.get(hideAllKey, "Force Hide All"), Icon.add, this::hideAll)
                .disabled(button -> !hasShownFiltered).padTop(10f).bottom().fillX();
        }).fill().expandY().uniform();

        if(Core.graphics.isPortrait()){
            cell2.padTop(10f);
        }else{
            cell2.padLeft(10f);
        }

        refilterTables();
    }

    /** 按当前搜索词和分类重新筛选方块, 再重建两栏. */
    private void refilterTables(){
        filteredContent = content.blocks().select(this::matches);
        rebuildTables();
    }

    /** 用当前筛选结果重建两栏, 同时更新两个批量按钮的可用状态. */
    private void rebuildTables(){
        hasHiddenFiltered = false;
        hasShownFiltered = false;
        for(Block block : filteredContent){
            if(contentSet.contains(block)){
                hasHiddenFiltered = true;
            }else{
                hasShownFiltered = true;
            }
            if(hasHiddenFiltered && hasShownFiltered) break;
        }
        rebuildTable(selectedTable, true);
        rebuildTable(deselectedTable, false);
    }

    /** 搜索同时匹配本地化名和内部名; 分类为空时不做分类限制. */
    private boolean matches(Block block){
        if(selectedCategory != null && block.category != selectedCategory) return false;
        if(contentSearch.isEmpty()) return true;

        String name = block.localizedName == null ? block.name : block.localizedName;
        return name.toLowerCase().contains(contentSearch) || block.name.toLowerCase().contains(contentSearch);
    }

    /**
     * 按当前筛选结果重建一侧网格; isSelected 为 true 时显示已隐藏 (对应原版 BannedContentDialog
     * 的 selectedTable), 为 false 时显示默认显示. 网格列数计算和空列表占位参考原版.
     */
    private void rebuildTable(Table table, boolean isSelected){
        table.clear();
        table.left();

        int cols = paneColumns();
        int i = 0;
        for(Block block : filteredContent){
            if(contentSet.contains(block) != isSelected) continue;

            addBlockButton(table, block, !isSelected);
            if(++i % cols == 0) table.row();
        }

        if(i == 0){
            table.add("@empty").width(buttonSize * cols).padBottom(5f).get().setAlignment(Align.center);
        }
    }

    /** 生成图标按钮; 图标缺失时用 cancel 占位, 名称缺失时退回内部名. */
    private void addBlockButton(Table table, Block block, boolean hide){
        var region = block.uiIcon;
        ImageButton button;
        if(region != null && region.found()){
            button = new ImageButton(Tex.whiteui, Styles.clearNonei);
            button.getStyle().imageUp = new TextureRegionDrawable(region);
        }else{
            button = new ImageButton(Icon.cancel, Styles.clearNonei);
        }
        button.resizeImage(8 * 4f);
        button.clicked(() -> setHidden(block, hide));
        if(block == highlightedBlock){
            // 只给目标按钮换状态背景, ImageButton 构造时复制了样式, 不影响其他方块.
            var style = button.getStyle();
            style.up = PlacementHighlight.accentBorder(style.up);
            style.over = PlacementHighlight.accentBorder(style.over);
            style.down = PlacementHighlight.accentBorder(style.down);
        }

        String name = block.localizedName == null ? block.name : block.localizedName;
        table.add(button).size(buttonSize).tooltip(name, true);
    }

    /**
     * 把工作副本的隐藏状态恢复为默认规则.
     * 选择了分类时只处理该分类; 未选择分类 (显示全部) 时处理全部分类.
     */
    private void restoreDefaults(){
        for(Block block : content.blocks()){
            if(selectedCategory != null && block.category != selectedCategory) continue;

            if(PlacementConfig.isDefaultHidden(block)){
                contentSet.add(block);
            }else{
                contentSet.remove(block);
            }
        }

        dirty = true;
        rebuildTables();
    }

    /** 只修改工作副本并标脏, 不直接写设置; 真正写入在 commitChanges(). */
    private void setHidden(Block block, boolean hide){
        if(hide){
            contentSet.add(block);
        }else{
            contentSet.remove(block);
        }

        dirty = true;
        rebuildTables();
    }

    /** 只把当前筛选结果移回默认显示栏; 不在当前筛选里的隐藏项不受影响. */
    private void showAll(){
        contentSet.removeAll(filteredContent);
        dirty = true;
        rebuildTables();
    }

    /** 只把当前筛选结果加入隐藏栏; 不在当前筛选里的方块保持原样. */
    private void hideAll(){
        contentSet.addAll(filteredContent);
        dirty = true;
        rebuildTables();
    }

    /** 对话框关闭时提交: 只有发生过修改才写 Core.settings 并请求重建菜单. */
    private void commitChanges(){
        if(!dirty) return;
        dirty = false;
        PlacementConfig.setHiddenBlocks(contentSet);
        PlacementHook.refresh();
    }
}
