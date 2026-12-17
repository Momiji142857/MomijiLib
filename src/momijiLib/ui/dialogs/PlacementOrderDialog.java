package momijiLib.ui.dialogs;

import arc.Core;
import arc.input.KeyCode;
import arc.math.Mathf;
import arc.math.geom.Vec2;
import arc.scene.Group;
import arc.scene.event.InputEvent;
import arc.scene.event.InputListener;
import arc.scene.event.Touchable;
import arc.scene.style.Drawable;
import arc.scene.ui.layout.Scl;
import arc.scene.ui.layout.Stack;
import arc.scene.ui.layout.Table;
import arc.struct.ObjectMap;
import arc.struct.ObjectSet;
import arc.struct.Seq;
import arc.util.Scaling;
import mindustry.gen.Icon;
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
 * 独立的建造菜单排序面板.
 * <p>
 * 按分类显示当前 content 中该分类的全部方块 (包括强制隐藏名单里的方块), 每行一个方块,
 * 从右侧把手拖动调整顺序. 只修改本面板的工作副本; 关闭时如果 {@code dirty} 才把自定义过的
 * 分类顺序写入 {@link PlacementConfig#orderKey} 并刷新菜单.
 * <p>
 * 拖拽的基本交互参考 NewHorizonMod 的 JumpGate.handleDrag: 仅从右侧把手区域起拖,
 * 用 {@code translation} 跟随. 这里额外实现了拖拽期间的实时预览: 被拖行作为悬浮层跟随,
 * 列表里按目标位置插入占位空行, 其余行实时重排; 拖拽监听挂在不会被重建的列表容器上.
 * <p>
 * 列表宽度复用 {@link HiddenBlocksDialog#paneWidth()}, 即强制隐藏面板单栏的宽度, 并居中显示;
 * 相邻行交替使用 {@link Styles#black6} / {@link Styles#grayPanel} 底色.
 * 拖拽时原位置到落点范围内的行 (含目标空行) 以及幽灵行额外叠加 {@link Pal#accent} 边框,
 * 用来标明哪些行发生了位移, 不改变原有行底色.
 * 如果设置里开启了建筑高亮, 当前选中或最近悬停的建筑所在分类会自动成为当前分类, 对应行在非拖拽时
 * 也叠加同样的 accent 边框; 该高亮按方块对象匹配, 所以拖拽后仍跟随同一个方块.
 * <p>
 * 只有手动调整过顺序的分类才保存自定义数据; 未自定义或重置的分类按 content 顺序生成工作副本.
 * 重置本分类会删除该分类的自定义数据, 重置全部会清空排序键; 排序面板里的默认/重置预览
 * 就是按 content 顺序生成的工作副本. 游戏内建造菜单显示前仍会按原版规则把当前不可放置的
 * 方块稳定排到后面, 这不写回保存的顺序.
 *
 * @author Momiji142857 (with DeepSeek)
 * @see PlacementConfig
 * @see PlacementHook
 * @since 2026-12-15
 */
public class PlacementOrderDialog extends BaseDialog{
    public static final String titleKey = "momiji-lib-placement-order";
    public static final String resetKey = titleKey + ".reset";
    public static final String resetAllKey = titleKey + ".reset-all";
    public static final String dragHandleKey = titleKey + ".drag-handle";

    /** 行高和行间距; 拖拽目标下标按二者换算. */
    private static final float rowHeight = 54f;
    private static final float rowGap = 4f;
    /** 每行右侧把手区域宽度, 只有从这里按下才开始拖拽, 其余区域留给滚动. */
    private static final float dragHandleWidth = 40f;

    /** 各分类的工作顺序; 打开时从配置生成, 关闭且有改动时写回. */
    private final ObjectMap<Category, Seq<Block>> orders = new ObjectMap<>();
    /** 当前工作副本中被用户自定义过顺序的分类; 提交时只保存这些分类. */
    private final ObjectSet<Category> customOrderCategories = new ObjectSet<>();
    /** 当前正常显示的方块行, 下标与当前分类工作顺序一致; 仅在非拖拽状态下可用. */
    private final Seq<Table> rows = new Seq<>();
    /** 按方块缓存的列表行控件; 拖拽重排时复用, 避免每次重建整行. */
    private final ObjectMap<Block, Table> rowCache = new ObjectMap<>();
    private final Vec2 tmpVec = new Vec2();

    private Table blockTable;
    /** 拖拽时浮动行所在的覆盖层, 和列表一起放在 Stack 中. */
    private GhostLayer ghostLayer;
    private final InputListener dragListener;
    private Category currentCategory = Category.values()[0];
    /** 设置开启时, 当前选中或最近悬停的建筑; 用于行高亮. */
    private Block highlightedBlock;
    private boolean dirty;

    private boolean dragging;
    private int dragFrom = -1;
    private int dragTo = -1;
    private Block dragBlock;
    private float dragStartStageY;
    private float dragStep;
    private float ghostStartY;
    private float ghostX;
    private Table ghostRow;

    public PlacementOrderDialog(){
        super(title());
        // 按钮顺序: 返回、重置此分类、全部重置.
        addCloseButton();
        // 与底部的“返回”按钮同尺寸, 放在同一个按钮栏里.
        buttons.button(Core.bundle.get(resetKey, "Reset This Category"), Icon.refresh, this::resetCurrent)
            .size(210f, 64f);
        buttons.button(Core.bundle.get(resetAllKey, "Reset All"), Icon.refresh, this::resetAll)
            .size(210f, 64f);
        dragListener = createDragListener();
        hidden(this::commitChanges);
        shown(this::build);
        resized(this::build);
    }

    /** 排序设置按钮和对话框标题共用的本地化文案. */
    public static String title(){
        return Core.bundle.get(titleKey, "Custom Order");
    }

    /** 先生成工作副本再打开; 排序界面的修改不会立即写设置. */
    public void showOrder(){
        loadOrders();
        highlightedBlock = PlacementHighlight.highlightedBlock();
        if(highlightedBlock != null){
            // 目标所在分类自动成为当前分类, 否则高亮行在别的分类页里看不到.
            currentCategory = highlightedBlock.category;
        }
        show();
    }

    /** 从配置生成所有分类的工作顺序. */
    private void loadOrders(){
        orders.clear();
        customOrderCategories.clear();
        for(Category category : Category.values()){
            orders.put(category, PlacementConfig.orderedBlocks(category));
            if(PlacementConfig.hasCustomOrder(category)){
                customOrderCategories.add(category);
            }
        }

        currentCategory = Category.values()[0];
        for(Category category : Category.values()){
            if(orders.get(category).size > 0){
                currentCategory = category;
                break;
            }
        }
        dirty = false;
    }

    /** 重建分类按钮行和列表. */
    private void build(){
        cancelDrag();
        if(orders.size == 0) loadOrders();

        cont.clear();
        cont.table(categories -> {
            categories.defaults().marginRight(4f);
            for(Category category : Category.values()){
                categories.button(ui.getIcon(category.name()), Styles.squareTogglei, () -> {
                    if(dragging) return;
                    currentCategory = category;
                    rebuildList();
                }).size(45f).update(i -> i.setChecked(currentCategory == category)).padLeft(4f);
            }
            categories.add("").padRight(4f);
        }).center().padBottom(8f).row();

        cont.table(area -> {
            area.add().growX().expandX();
            Stack stack = new Stack();

            Table paneTable = new Table(t -> t.pane(table -> blockTable = table).fill().expand());
            ghostLayer = new GhostLayer();
            ghostLayer.touchable = Touchable.disabled;
            stack.add(paneTable);
            stack.add(ghostLayer);

            // 与强制隐藏面板的单栏宽度一致, 左右留出等宽空白来居中.
            area.add(stack).fill().expandY().width(HiddenBlocksDialog.paneWidth());
            area.add().growX().expandX();
        }).fill().expand().row();

        blockTable.addCaptureListener(dragListener);
        rebuildList();
    }

    /** 按当前分类的工作顺序重建行列表; 拖拽中则重建预览列表. */
    private void rebuildList(){
        if(blockTable == null) return;

        // 不能调用 clear(), 否则会把持久拖拽监听器一起清掉;
        // 清空子行不会取消挂在列表容器上的触控焦点.
        blockTable.clearChildren();
        blockTable.top().left();
        rows.clear();

        Seq<Block> list = orders.get(currentCategory);
        if(list == null || list.isEmpty()){
            blockTable.add("@empty").pad(10f);
            return;
        }

        if(dragging){
            Seq<Block> remaining = new Seq<>();
            for(Block block : list){
                if(block != dragBlock){
                    remaining.add(block);
                }
            }

            int visual = 0;
            for(int i = 0; i <= remaining.size; i++){
                if(i == dragTo){
                    addPlaceholder(visual++);
                }
                if(i < remaining.size){
                    addRow(remaining.get(i), visual++);
                }
            }
        }else{
            for(int i = 0; i < list.size; i++){
                addRow(list.get(i), i);
            }
        }
    }

    /** 创建一行方块的控件 (图标 + 名称 + 拖动把手), 不设置底色. */
    private Table createRow(Block block){
        Table row = new Table();
        row.left().marginLeft(8f).marginRight(8f);

        if(block.uiIcon != null && block.uiIcon.found()){
            row.image(block.uiIcon).size(36f).scaling(Scaling.fit).padRight(8f);
        }else{
            row.image(Icon.cancel).size(36f).scaling(Scaling.fit).padRight(8f);
        }

        String name = block.localizedName == null ? block.name : block.localizedName;
        row.add(name).growX().left().padRight(8f).get().setEllipsis(true);
        row.image(Icon.move).size(24f).color(Pal.lightishGray).padRight(8f)
            .tooltip(Core.bundle.get(dragHandleKey, "Drag to reorder"));
        return row;
    }

    /** 取得方块对应的行控件; 首次使用时创建, 之后复用. */
    private Table rowFor(Block block){
        Table row = rowCache.get(block);
        if(row == null){
            row = createRow(block);
            rowCache.put(block, row);
        }
        return row;
    }

    /** 把一行加到列表里, 更新底色并记录用于点击检测的行对象. */
    private void addRow(Block block, int stripeIndex){
        Table row = rowFor(block);
        row.setBackground(rowBackground(stripeIndex, inDragRange(stripeIndex) || block == highlightedBlock));
        rows.add(row);
        addRowActor(row);
    }

    /** 添加拖拽预览用的空行占位. */
    private void addPlaceholder(int stripeIndex){
        addRowActor(new Table(rowBackground(stripeIndex, inDragRange(stripeIndex))));
    }

    private void addRowActor(Table row){
        blockTable.add(row).growX().height(rowHeight).padBottom(rowGap).row();
    }

    /** 行底色: 黑 / 灰交替; 拖拽受影响范围再叠加 accent 边框. */
    private static Drawable rowBackground(int index, boolean accentBorder){
        Drawable base = (index & 1) == 0 ? Styles.black6 : Styles.grayPanel;
        return accentBorder ? PlacementHighlight.accentBorder(base) : base;
    }

    /** 当前行的预览下标是否处于拖拽起点与落点之间 (含两端). */
    private boolean inDragRange(int index){
        if(!dragging) return false;
        return index >= Math.min(dragFrom, dragTo) && index <= Math.max(dragFrom, dragTo);
    }

    /**
     * 列表容器的持久拖拽监听器. 列表行会在拖拽过程中重建, 所以触控焦点必须留在容器上.
     * 命中检测在 touchDown 时按各行的右侧把手区域进行.
     */
    private InputListener createDragListener(){
        return new InputListener(){
            @Override
            public boolean touchDown(InputEvent event, float x, float y, int pointer, KeyCode button){
                if(dragging || rows.size == 0) return false;

                for(int i = 0; i < rows.size; i++){
                    Table row = rows.get(i);
                    tmpVec.set(event.stageX, event.stageY);
                    row.stageToLocalCoordinates(tmpVec);
                    if(tmpVec.x > row.getWidth() - Scl.scl(dragHandleWidth) && tmpVec.y >= 0f && tmpVec.y <= row.getHeight()){
                        beginDrag(i, row, event.stageY);
                        event.stop();
                        return true;
                    }
                }
                return false;
            }

            @Override
            public void touchDragged(InputEvent event, float x, float y, int pointer){
                if(!dragging) return;

                float dy = event.stageY - dragStartStageY;
                if(ghostRow != null){
                    ghostRow.setPosition(ghostX, ghostStartY + dy);
                }

                int size = currentOrderSize();
                int next = Mathf.clamp(dragFrom - Math.round(dy / dragStep), 0, Math.max(size - 1, 0));
                if(next != dragTo){
                    dragTo = next;
                    rebuildList();
                }
                event.stop();
            }

            @Override
            public void touchUp(InputEvent event, float x, float y, int pointer, KeyCode button){
                if(!dragging) return;
                event.stop();
                // 触控焦点被系统取消时不提交位置, 只还原列表.
                endDrag(!event.isTouchFocusCancel());
            }
        };
    }

    /** 开始拖拽: 记录来源, 创建悬浮行, 并立即用占位空行重排预览. */
    private void beginDrag(int index, Table row, float stageY){
        Seq<Block> list = orders.get(currentCategory);
        if(list == null || index < 0 || index >= list.size || ghostLayer == null) return;

        dragging = true;
        dragFrom = index;
        dragTo = index;
        dragBlock = list.get(index);
        dragStartStageY = stageY;
        dragStep = Math.max(1f, row.getHeight() + Scl.scl(rowGap));

        tmpVec.set(0f, 0f);
        row.localToStageCoordinates(tmpVec);
        ghostLayer.stageToLocalCoordinates(tmpVec);
        ghostX = tmpVec.x;
        ghostStartY = tmpVec.y;

        Table ghost = createRow(dragBlock);
        ghost.setBackground(rowBackground(dragFrom, inDragRange(dragFrom) || dragBlock == highlightedBlock));
        ghost.touchable = Touchable.disabled;
        ghost.setBounds(ghostX, ghostStartY, row.getWidth(), row.getHeight());
        ghostLayer.clearChildren();
        ghostLayer.addChild(ghost);
        ghostLayer.validate();
        ghostRow = ghost;

        rebuildList();
    }

    /** 结束拖拽; commit 为 true 时把当前目标位置写回工作顺序, 否则放弃本次拖拽. */
    private void endDrag(boolean commit){
        if(!dragging) return;
        dragging = false;

        if(commit && dragFrom >= 0 && dragTo >= 0 && dragFrom != dragTo && dragBlock != null){
            Seq<Block> list = orders.get(currentCategory);
            if(list != null && dragFrom < list.size && dragTo < list.size){
                list.insert(dragTo, list.remove(dragFrom));
                customOrderCategories.add(currentCategory);
                dirty = true;
            }
        }

        dragBlock = null;
        dragFrom = dragTo = -1;
        ghostRow = null;
        if(ghostLayer != null) ghostLayer.clearChildren();
        rebuildList();
    }

    /** 取消未完成的拖拽状态, 不写回工作顺序; 由重建界面时调用. */
    private void cancelDrag(){
        if(!dragging) return;
        dragging = false;
        dragBlock = null;
        dragFrom = dragTo = -1;
        ghostRow = null;
        if(ghostLayer != null) ghostLayer.clearChildren();
    }

    private int currentOrderSize(){
        Seq<Block> list = orders.get(currentCategory);
        return list == null ? 0 : list.size;
    }

    /** 把当前分类的工作顺序恢复成普通建造菜单的默认顺序. */
    private void resetCurrent(){
        if(dragging) return;
        orders.put(currentCategory, PlacementConfig.defaultOrderedBlocks(currentCategory));
        customOrderCategories.remove(currentCategory);
        dirty = true;
        rebuildList();
    }

    /** 把所有分类都恢复成普通建造菜单的默认顺序. */
    private void resetAll(){
        if(dragging) return;
        for(Category category : Category.values()){
            orders.put(category, PlacementConfig.defaultOrderedBlocks(category));
        }
        customOrderCategories.clear();
        dirty = true;
        rebuildList();
    }

    /** 关闭时只提交仍有自定义排序的分类; 未修改则什么都不写. */
    private void commitChanges(){
        if(!dirty) return;
        dirty = false;

        Seq<String> next = new Seq<>();
        for(Category category : Category.values()){
            if(!customOrderCategories.contains(category)) continue;
            Seq<Block> list = orders.get(category);
            if(list == null) continue;
            for(Block block : list){
                next.add(block.name);
            }
        }

        PlacementConfig.setOrderNames(next);
        PlacementHook.refresh();
    }

    /** Group 是抽象类; 拖拽覆盖层不需要额外行为, 用空子类实例化. */
    private static class GhostLayer extends Group{
    }
}
