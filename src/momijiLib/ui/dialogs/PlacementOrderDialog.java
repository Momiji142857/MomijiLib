package momijiLib.ui.dialogs;

import arc.Core;
import arc.scene.event.Touchable;
import arc.scene.style.Drawable;
import arc.scene.ui.Dialog;
import arc.scene.ui.ImageButton;
import arc.scene.ui.Label;
import arc.scene.ui.ScrollPane;
import arc.scene.ui.layout.Stack;
import arc.scene.ui.layout.Table;
import arc.struct.ObjectMap;
import arc.struct.ObjectSet;
import arc.struct.Seq;
import arc.util.Align;
import arc.util.Timer;
import mindustry.Vars;
import mindustry.gen.Icon;
import mindustry.type.Category;
import mindustry.ui.Styles;
import mindustry.ui.dialogs.BaseDialog;
import mindustry.world.Block;
import momijiLib.LibLoad;
import momijiLib.LibSettings;
import momijiLib.MindustryXCompat;
import momijiLib.ui.Highlighter;
import momijiLib.ui.IconGridDrag;
import momijiLib.ui.fragments.PlacementConfig;
import momijiLib.ui.fragments.PlacementHook;

/**
 * 建造菜单的独立排序界面.
 * <p>
 * 每次只显示一个分类, 分类内全部方块按建造栏列数排成图标网格.
 * 排序只修改工作副本, 关闭时保存并请求重建建造菜单.
 * 搜索只高亮命中的方块和分类图标, 临时隐藏只影响本次显示.
 *
 * @author Momiji142857 (with DeepSeek)
 * @since 2026-12-27
 */
public class PlacementOrderDialog extends BaseDialog{
    /** 对话框文本 key 的公共前缀及派生 key. */
    private static final String
            keyPrefix = "momiji-lib-placement-order",
            resetKey = keyPrefix + ".reset",
            resetAllKey = keyPrefix + ".reset-all",
            previewHiddenKey = keyPrefix + ".preview-hidden";

    /** 网格单元边长. */
    private static final float buttonSize = 50f;
    /** 图标边长. */
    private static final float iconSize = 32f;
    /** 搜索防抖时间, 秒. */
    private static final float searchDelay = 0.2f;

    /** 各分类的完整工作顺序. */
    private final ObjectMap<Category, Seq<Block>> orders = new ObjectMap<>();
    /** 工作副本中已有自定义顺序的分类. */
    private final ObjectSet<Category> customOrderCategories = new ObjectSet<>();
    /** 是否有待提交的排序修改. */
    private boolean dirty;

    /** 当前显示的分类, 始终非空. */
    private Category selectedCategory = Category.values()[0];
    /** 当前网格列数. */
    private int columns = 4;
    /** 是否在预览时隐藏名单中的方块. */
    private boolean previewHidden;
    /** 隐藏名单快照, 只用于临时隐藏预览. */
    private final ObjectSet<Block> hiddenBlocks = new ObjectSet<>();
    /** 当前实际显示的方块, 拖拽时保留拖动前的列表. */
    private final Seq<Block> visibleBlocks = new Seq<>();

    /** 当前建造菜单选中的建筑, 仅在开启设置时保存. */
    private Block selectedBlock;
    /** 打开时是否启用选中建筑高亮. */
    private boolean highlightSelected;
    /** accent 高亮, 用于搜索命中和选中建筑. */
    private final Highlighter<Block> accentHighlighter = new Highlighter<>();
    /** accent 高亮目标, 由选中建筑和搜索命中合并. */
    private final Seq<Block> accentTargets = new Seq<>();
    /** accent 方块按钮各状态的带框背景. */
    private final Drawable accentUp = accentHighlighter.border(null);
    private final Drawable accentOver = accentHighlighter.border(Styles.clearNonei.over);
    private final Drawable accentDown = accentHighlighter.border(Styles.clearNonei.down);
    /** accent 高亮, 用于有搜索结果的分类图标. */
    private final Highlighter<Category> categoryHighlighter = new Highlighter<>();
    /** accent 分类图标各状态的带框背景. */
    private final Drawable categoryUp = categoryHighlighter.border(Styles.squareTogglei.up);
    private final Drawable categoryOver = categoryHighlighter.border(Styles.squareTogglei.over);
    private final Drawable categoryDown = categoryHighlighter.border(Styles.squareTogglei.down);
    private final Drawable categoryChecked = categoryHighlighter.border(Styles.squareTogglei.checked);

    /** 输入框当前搜索词, 已规范化. */
    private String searchText = "";
    /** 已经执行并反映到界面上的搜索词. */
    private String activeSearch = "";
    /** 防抖中的搜索任务. */
    private Timer.Task searchTask;
    /** 小写搜索文本缓存. */
    private final ObjectMap<Block, String> searchTextCache = new ObjectMap<>();
    /** 当前搜索命中的全部可显示方块. */
    private final Seq<Block> searchMatches = new Seq<>();
    /** 有搜索结果的分类, 按分类按钮顺序排列. */
    private final Seq<Category> matchedCategories = new Seq<>();
    /** 有搜索结果的分类集合. */
    private final ObjectSet<Category> matchedCategorySet = new ObjectSet<>();
    /** 拖拽期间搜索到期时, 挂起到松手后再跳转. */
    private boolean jumpAfterDrag;

    /** 按方块复用的图标按钮. */
    private final ObjectMap<Block, ImageButton> blockButtons = new ObjectMap<>();
    /** 当前布局中的分类按钮. */
    private final ObjectMap<Category, ImageButton> categoryButtons = new ObjectMap<>();
    /** 滚动区域内的网格表格. */
    private Table blockTable;
    /** 显示当前按住拖动方块的名称. */
    private Label nameLabel;
    /** 图标网格拖拽控制器. */
    private final IconGridDrag<Block> drag;

    /** 建立对话框并注册关闭, 显示和尺寸变化回调. */
    public PlacementOrderDialog(){
        super(title());
        addCloseButton();
        buttons.button(Core.bundle.get(resetKey, "Reset This Category"), Icon.refresh, this::resetCurrent)
               .size(210f, 64f);
        buttons.button(Core.bundle.get(resetAllKey, "Reset All"), Icon.refresh, this::resetAll)
               .size(210f, 64f);

        drag = new IconGridDrag<>(new IconGridDrag.Host<>(){
            @Override
            public Seq<Block> order(){
                return orders.get(selectedCategory);
            }

            @Override
            public int columns(){
                return columns;
            }

            @Override
            public ImageButton button(Block block){
                return blockButton(block);
            }

            @Override
            public void move(int from, int to){
                Seq<Block> order = orders.get(selectedCategory);
                if(order != null && from >= 0 && to >= 0 && from < order.size && to < order.size){
                    order.insert(to, order.remove(from));
                    customOrderCategories.add(selectedCategory);
                    dirty = true;
                }
            }

            @Override
            public boolean canDrag(){
                return !previewHidden;
            }

            @Override
            public void onDragStateChanged(Block dragged){
                updateNameLabel();
            }

            @Override
            public void refreshStyles(){
                refreshVisibleStyles();
            }

            @Override
            public void onDragFinished(){
                if(jumpAfterDrag){
                    jumpAfterDrag = false;
                    maybeAutoJump();
                }
                rebuildList();
            }

            @Override
            public void styleGhost(ImageButton button){
                PlacementDialogUtils.setBlockBackground(button, Styles.clearNonei.up, Styles.clearNonei.over, Styles.clearNonei.down);
            }
        });

        hidden(this::onHidden);
        shown(this::build);
    }

    /** 设置按钮和对话框共用的标题. */
    public static String title(){
        return Core.bundle.get(keyPrefix, "Custom Order");
    }

    /** 取得工作副本和本次高亮目标, 再显示对话框. */
    @Override
    public Dialog show(){
        cancelSearchTask();
        drag.cancel();
        loadOrders();

        // 搜索和本次打开的状态统一重置.
        searchText = "";
        activeSearch = "";
        searchTextCache.clear();
        searchMatches.clear();
        matchedCategories.clear();
        matchedCategorySet.clear();
        jumpAfterDrag = false;
        previewHidden = false;
        dirty = false;

        // 重新读取隐藏名单快照, 清空上次打开的高亮.
        hiddenBlocks.clear();
        hiddenBlocks.addAll(PlacementConfig.getHiddenBlocks());
        categoryHighlighter.clear();
        accentHighlighter.clear();
        accentTargets.clear();
        drag.clearMoved();

        highlightSelected = LibSettings.highlightSelectedEnabled();
        selectedBlock = highlightSelected && Vars.control != null && Vars.control.input != null
                        ? Vars.control.input.block : null;
        refreshAccentTargets();
        LibLoad.testLog(PlacementOrderDialog.class, "打开: 分类 = @, 自定义分类 = @, 隐藏 = @, 高亮选中 = @",
                        selectedCategory, customOrderCategories.size, hiddenBlocks.size, highlightSelected);
        return super.show();
    }

    /** 关闭时取消未完成操作并提交已完成的排序修改. */
    private void onHidden(){
        cancelSearchTask();
        drag.cancel();
        commitChanges();
    }

    /** 从配置生成所有分类的完整工作顺序. */
    private void loadOrders(){
        orders.clear();
        customOrderCategories.clear();

        ObjectMap<Category, Seq<Block>> initial = PlacementConfig.getOrderedBlocksByCategory();
        for(Category category : Category.values()){
            Seq<Block> list = initial.get(category);
            orders.put(category, list != null ? list : new Seq<>());
            if(PlacementConfig.hasCustomOrder(category)) customOrderCategories.add(category);
        }

        selectedCategory = Category.values()[0];
        for(Category category : Category.values()){
            if(!orders.get(category).isEmpty()){
                selectedCategory = category;
                break;
            }
        }
    }

    /** 只保存仍有自定义顺序的分类, 未修改时直接返回. */
    private void commitChanges(){
        if(!dirty) return;

        Seq<String> names = new Seq<>();
        for(Category category : Category.values()){
            if(!customOrderCategories.contains(category)) continue;
            Seq<Block> list = orders.get(category);
            if(list == null) continue;
            for(Block block : list) names.add(block.name);
        }

        PlacementConfig.saveCustomOrder(names);
        LibLoad.testLog(PlacementOrderDialog.class, "保存自定义排序: @ 个自定义分类, @ 个方块名",
                        customOrderCategories.size, names.size);
        dirty = false;
        PlacementHook.refresh();
    }

    /** 建立搜索, 分类, 名称区, 图标网格和滚动区域. */
    private void build(){
        if(drag.isDragging()) drag.cancel();
        jumpAfterDrag = false;

        cont.clear();
        categoryButtons.clear();
        blockTable = null;
        nameLabel = null;
        columns = MindustryXCompat.placementColumns(4);

        cont.table(top -> {
            top.table(s -> {
                s.add("@search").padRight(10);
                var field = s.field(searchText, this::scheduleSearch).get();
                s.button(Icon.cancel, Styles.emptyi, () -> {
                    field.setText("");
                    clearSearch();
                }).padLeft(10f).size(35f);
            }).growX().row();

            top.table(c -> {
                for(Category category : Category.values()){
                    ImageButton button = c.button(Vars.ui.getIcon(category.name()), Styles.squareTogglei,
                                                  () -> selectCategory(category)).size(buttonSize).get();
                    button.setChecked(category == selectedCategory);
                    categoryButtons.put(category, button);
                }
            }).center().padTop(8f).row();

            top.table(info -> {
                info.check(Core.bundle.get(previewHiddenKey, "Preview Actual Display"), previewHidden,
                           this::setPreviewHidden).center().row();
                nameLabel = info.add("").growX().center().get();
                nameLabel.setAlignment(Align.center);
                nameLabel.setEllipsis(true);
            }).growX().padTop(4f).row();
        }).growX().pad(6f);
        cont.row();

        // 滚动网格与透明拖拽覆盖层叠放.
        Stack stack = new Stack();
        stack.add(new Table(t -> {
            ScrollPane pane = t.pane(table -> {
                blockTable = table;
                blockTable.top().center();
            }).fill().expand().get();
            pane.setScrollingDisabled(false, false);
        }));
        var overlay = drag.overlay();
        if(overlay.parent != null) overlay.remove();
        stack.add(overlay);

        cont.add(stack).grow();
        cont.row();
        drag.attach(blockTable);

        updateCategoryStyles();
        rebuildList();
    }

    /** 切换显示分类, 重复选择当前分类不会清空选择. */
    private void selectCategory(Category category){
        if(drag.isDragging()){
            syncCategorySelection();
            return;
        }

        boolean changed = selectedCategory != category;
        selectedCategory = category;
        jumpAfterDrag = false;
        syncCategorySelection();
        if(changed) rebuildList();
    }

    /** 使分类按钮的勾选状态与 selectedCategory 一致. */
    private void syncCategorySelection(){
        for(ObjectMap.Entry<Category, ImageButton> entry : categoryButtons){
            entry.value.setChecked(entry.key == selectedCategory);
        }
    }

    /** 按搜索命中刷新分类图标背景, 不重建按钮. */
    private void updateCategoryStyles(){
        for(ObjectMap.Entry<Category, ImageButton> entry : categoryButtons){
            boolean highlighted = categoryHighlighter.contains(entry.key);
            var style = entry.value.getStyle();
            style.up = highlighted ? categoryUp : Styles.squareTogglei.up;
            style.over = highlighted ? categoryOver : Styles.squareTogglei.over;
            style.down = highlighted ? categoryDown : Styles.squareTogglei.down;
            style.checked = highlighted ? categoryChecked : Styles.squareTogglei.checked;
        }
    }

    /** 打开或关闭临时隐藏预览, 不修改工作顺序. */
    private void setPreviewHidden(boolean enabled){
        if(previewHidden == enabled) return;
        if(drag.isDragging()) drag.cancel();

        previewHidden = enabled;
        jumpAfterDrag = false;
        refreshSearchResults();
        maybeAutoJump();
        rebuildList();
    }

    /** 按当前分类和预览状态重建网格. */
    private void rebuildList(){
        if(blockTable == null) return;

        // clear() 会清掉监听, 这里只替换子元素, 保留拖拽监听.
        blockTable.clearChildren();
        blockTable.top().center();

        Seq<Block> order = orders.get(selectedCategory);
        int cells = 0;

        if(order != null){
            visibleBlocks.clear();
            for(int i = 0; i < order.size; i++){
                Block block = order.get(i);
                if(previewHidden && hiddenBlocks.contains(block)) continue;

                visibleBlocks.add(block);
                addBlockCell(blockTable, block);
                if(++cells % columns == 0) blockTable.row();
            }
        }

        if(cells == 0){
            blockTable.add("@empty").pad(10f);
        }else{
            // 补齐末行, 保持网格宽度为 columns * buttonSize.
            int missing = (columns - cells % columns) % columns;
            for(int i = 0; i < missing; i++) blockTable.add().size(buttonSize);
        }

        // 立即布局, 保证拖拽坐标换算读到最新位置.
        blockTable.invalidate();
        blockTable.validate();
        updateNameLabel();
    }

    /** 更新当前网格里非悬浮按钮的背景状态. */
    private void refreshVisibleStyles(){
        for(int i = 0; i < visibleBlocks.size; i++){
            Block block = visibleBlocks.get(i);
            if(drag.isDragging() && block == drag.dragged()) continue;
            ImageButton button = blockButtons.get(block);
            if(button != null && button.parent == blockTable) applyBlockStyle(button, block);
        }
    }

    /** 取得或创建方块图标按钮. */
    private ImageButton blockButton(Block block){
        ImageButton button = blockButtons.get(block);
        if(button != null) return button;

        button = PlacementDialogUtils.createBlockButton(block, iconSize);
        blockButtons.put(block, button);
        return button;
    }

    /** 把一个真实方块按钮放入网格, 首次创建时挂上名称提示. */
    private void addBlockCell(Table table, Block block){
        boolean created = !blockButtons.containsKey(block);
        ImageButton button = blockButton(block);
        if(button.parent != null) button.remove();

        button.touchable = Touchable.enabled;
        applyBlockStyle(button, block);
        var cell = table.add(button).size(buttonSize);
        if(created) cell.tooltip(PlacementDialogUtils.displayName(block));
    }

    /** 普通方块优先显示绿色移动框, 其次显示 accent 搜索或选中框. */
    private void applyBlockStyle(ImageButton button, Block block){
        if(drag.isMoved(block)){
            PlacementDialogUtils.setBlockBackground(button, drag.movedUp(), drag.movedOver(), drag.movedDown());
        }else if(accentHighlighter.contains(block)){
            PlacementDialogUtils.setBlockBackground(button, accentUp, accentOver, accentDown);
        }else{
            PlacementDialogUtils.setBlockBackground(button, Styles.clearNonei.up, Styles.clearNonei.over, Styles.clearNonei.down);
        }
    }

    /** 更新按住拖动方块的名称显示. */
    private void updateNameLabel(){
        if(nameLabel == null) return;
        Block block = drag.dragged();
        nameLabel.setText(block == null ? "" : PlacementDialogUtils.displayName(block));
    }

    /** 搜索词变化时重置防抖任务, 清空时立即清除搜索结果. */
    private void scheduleSearch(String value){
        String next = PlacementDialogUtils.normalizeSearch(value);
        if(next.equals(searchText)) return;
        searchText = next;
        cancelSearchTask();

        if(searchText.isEmpty()){
            activeSearch = "";
            jumpAfterDrag = false;
            refreshSearchResults();
            refreshVisibleStyles();
            return;
        }

        if(searchText.equals(activeSearch)) return;
        searchTask = Timer.schedule(() -> {
            searchTask = null;
            if(!isShown()) return;
            executeSearch();
        }, searchDelay);
    }

    /** 立即清空搜索词, 取消未执行的任务并清除高亮. */
    private void clearSearch(){
        cancelSearchTask();
        searchText = "";
        if(activeSearch.isEmpty()) return;

        activeSearch = "";
        jumpAfterDrag = false;
        refreshSearchResults();
        refreshVisibleStyles();
    }

    /** 取消正在等待的搜索任务. */
    private void cancelSearchTask(){
        if(searchTask != null){
            searchTask.cancel();
            searchTask = null;
        }
    }

    /** 防抖到期后真正执行搜索. */
    private void executeSearch(){
        activeSearch = searchText;
        refreshSearchResults();

        if(drag.isDragging()){
            jumpAfterDrag = shouldAutoJump();
            refreshVisibleStyles();
        }else if(maybeAutoJump()){
            rebuildList();
        }else{
            refreshVisibleStyles();
        }

        LibLoad.testLog(PlacementOrderDialog.class, "执行搜索: '@', 命中 @, 分类 @, 当前 @, 拖拽 @",
                        activeSearch, searchMatches.size, matchedCategories.size, selectedCategory, drag.isDragging());
    }

    /** 在所有分类中计算搜索命中的方块和分类. */
    private void refreshSearchResults(){
        searchMatches.clear();
        matchedCategories.clear();
        matchedCategorySet.clear();

        if(!activeSearch.isEmpty()){
            for(Block block : Vars.content.blocks()){
                if(block.category == null) continue;
                if(previewHidden && hiddenBlocks.contains(block)) continue;
                if(!PlacementDialogUtils.matchesSearch(searchTextCache, block, activeSearch)) continue;

                searchMatches.add(block);
                matchedCategorySet.add(block.category);
            }
            // 按分类按钮顺序收集有结果的分类, 供自动跳转使用.
            for(Category category : Category.values()){
                if(matchedCategorySet.contains(category)) matchedCategories.add(category);
            }
        }

        categoryHighlighter.set(matchedCategories);
        refreshAccentTargets();
        updateCategoryStyles();
    }

    /** 搜索命中和选中建筑合并为同一组 accent 目标. */
    private void refreshAccentTargets(){
        accentTargets.clear();
        if(highlightSelected && selectedBlock != null) accentTargets.add(selectedBlock);
        accentTargets.addAll(searchMatches);
        accentHighlighter.set(accentTargets);
    }

    /** 当前分类没有结果而其他分类有时返回 true. */
    private boolean shouldAutoJump(){
        return !activeSearch.isEmpty() && !matchedCategories.isEmpty()
                && !matchedCategories.contains(selectedCategory);
    }

    /** 需要时切换到分类按钮顺序中的第一个有结果的分类. */
    private boolean maybeAutoJump(){
        if(!shouldAutoJump()) return false;
        LibLoad.testLog(PlacementOrderDialog.class, "搜索自动切换分类: @ -> @",
                        selectedCategory, matchedCategories.first());
        selectedCategory = matchedCategories.first();
        jumpAfterDrag = false;
        syncCategorySelection();
        return true;
    }

    /** 把当前分类的工作顺序恢复为 content 顺序. */
    private void resetCurrent(){
        if(drag.isDragging()) return;
        if(!customOrderCategories.remove(selectedCategory)) return;

        orders.put(selectedCategory, PlacementConfig.getContentOrderedBlocks(selectedCategory));
        dirty = true;
        rebuildList();
    }

    /** 把所有分类的工作顺序恢复为 content 顺序. */
    private void resetAll(){
        if(drag.isDragging() || customOrderCategories.isEmpty()) return;

        for(Category category : Category.values()){
            orders.put(category, PlacementConfig.getContentOrderedBlocks(category));
        }
        customOrderCategories.clear();
        dirty = true;
        rebuildList();
    }
}
