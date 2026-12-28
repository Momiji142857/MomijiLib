package momijiLib.ui;

import arc.input.KeyCode;
import arc.math.Mathf;
import arc.math.geom.Vec2;
import arc.scene.Element;
import arc.scene.Group;
import arc.scene.event.InputEvent;
import arc.scene.event.InputListener;
import arc.scene.event.Touchable;
import arc.scene.style.Drawable;
import arc.scene.ui.ImageButton;
import arc.scene.ui.layout.Cell;
import arc.scene.ui.layout.Table;
import arc.struct.Seq;
import mindustry.graphics.Pal;
import mindustry.ui.Styles;

/**
 * 图标网格拖拽排序控制器.
 * <p>
 * 用于以 Table 网格排列 ImageButton, 并用 Seq 保存顺序的界面.
 * 宿主在每次重建网格后调用 {@link #attach(Table)}, 把 {@link #overlay()} 叠放在网格上方,
 * 并在 Host 回调中处理顺序提交和样式刷新.
 *
 * @author Momiji142857 (with DeepSeek)
 * @since 2026-12-28
 */
public class IconGridDrag<T>{
    /** 拖拽交互所需的宿主回调. */
    public interface Host<T>{
        /** 当前顺序. 拖拽期间不应改变. */
        Seq<T> order();
        /** 网格列数. */
        int columns();
        /** 取得项目对应的图标按钮. */
        ImageButton button(T item);
        /** 提交位置变化: 把 from 处的项目移到 to. */
        void move(int from, int to);
        /** 是否允许开始拖拽, 例如列表被隐藏时返回 false. */
        default boolean canDrag(){
            return true;
        }
        /** 拖拽状态变化时调用, dragged 为 null 表示结束或取消. */
        default void onDragStateChanged(T dragged){
        }
        /** 需要在拖拽预览变化后刷新按钮样式时调用. */
        default void refreshStyles(){
        }
        /** 拖拽结束(提交或触摸取消)后调用, 用于重建网格. */
        default void onDragFinished(){
        }
        /** 悬浮图标开始拖拽时的样式处理. */
        default void styleGhost(ImageButton button){
        }
    }

    /** 宿主回调. */
    private final Host<T> host;
    /** 挂在网格上的拖拽监听器. */
    private final InputListener listener;
    /** 拖拽预览时排除被拖项目的复用缓冲. */
    private final Seq<T> remaining = new Seq<>();
    /** 位移高亮目标缓冲. */
    private final Seq<T> movedScratch = new Seq<>();
    /** 坐标换算复用对象. */
    private final Vec2 tmpVec = new Vec2();
    /** 位移高亮. */
    private final Highlighter<T> movedHighlighter = new Highlighter<>(Pal.heal);
    /** 位移项目按钮的正常, 悬停和按下背景. */
    private final Drawable movedUp = movedHighlighter.border(null);
    private final Drawable movedOver = movedHighlighter.border(Styles.clearNonei.over);
    private final Drawable movedDown = movedHighlighter.border(Styles.clearNonei.down);
    /** 悬浮拖拽图标所在的覆盖层. */
    private final GhostLayer overlay = new GhostLayer();
    /** 当前绑定的网格. */
    private Table grid;
    /** 拖拽预览中的空占位格. */
    private Table placeholder;

    /** 是否正在拖拽. */
    private boolean dragging;
    /** 正在拖动的项目. */
    private T dragged;
    /** 被拖项目和当前目标的顺序下标. */
    private int dragFrom = -1, dragTo = -1;
    /** 按下时的舞台坐标. */
    private float dragStartStageX, dragStartStageY;
    /** 悬浮图标在覆盖层内的起始位置. */
    private float ghostStartX, ghostStartY;

    public IconGridDrag(Host<T> host){
        if(host == null) throw new IllegalArgumentException("host cannot be null");
        this.host = host;
        overlay.touchable = Touchable.disabled;
        listener = createListener();
    }

    /** Group 是抽象类, 拖拽覆盖层只需要作为容器. */
    private static class GhostLayer extends Group{
    }

    /** 绑定当前网格并挂上拖拽监听; 每次重建网格后调用. */
    public void attach(Table grid){
        if(this.grid != null) this.grid.removeCaptureListener(listener);
        this.grid = grid;
        if(placeholder != null && placeholder.parent != null) placeholder.remove();
        if(grid != null) grid.addCaptureListener(listener);
    }

    /** 叠放在网格上方的悬浮图标覆盖层. */
    public Group overlay(){
        return overlay;
    }

    /** 是否正在拖拽. */
    public boolean isDragging(){
        return dragging;
    }

    /** 当前正在拖动的项目, 未拖拽时为 null. */
    public T dragged(){
        return dragged;
    }

    /** 该项目是否处于拖拽位移高亮中. */
    public boolean isMoved(T item){
        return movedHighlighter.contains(item);
    }

    /** 位移高亮的正常状态背景. */
    public Drawable movedUp(){
        return movedUp;
    }

    /** 位移高亮的悬停状态背景. */
    public Drawable movedOver(){
        return movedOver;
    }

    /** 位移高亮的按下状态背景. */
    public Drawable movedDown(){
        return movedDown;
    }

    /** 清除位移高亮. */
    public void clearMoved(){
        movedHighlighter.clear();
        movedScratch.clear();
    }

    /** 取消当前拖拽, 恢复网格原顺序, 不提交位置变化. */
    public void cancel(){
        if(!dragging) return;
        overlay.clearChildren();
        restoreGrid();
        finishDragState();
        host.refreshStyles();
    }

    /** 网格上的持久拖拽监听器. */
    private InputListener createListener(){
        return new InputListener(){
            @Override
            public boolean touchDown(InputEvent event, float x, float y, int pointer, KeyCode button){
                if(dragging || grid == null || !host.canDrag()) return false;
                Seq<T> order = host.order();
                if(order == null || order.isEmpty()) return false;

                tmpVec.set(event.stageX, event.stageY);
                grid.stageToLocalCoordinates(tmpVec);
                for(int i = 0; i < order.size; i++){
                    ImageButton actor = host.button(order.get(i));
                    if(actor == null || actor.parent != grid) continue;

                    if(tmpVec.x >= actor.x && tmpVec.x < actor.x + actor.getWidth()
                            && tmpVec.y >= actor.y && tmpVec.y < actor.y + actor.getHeight()){
                        beginDrag(i, actor, event.stageX, event.stageY);
                        event.stop();
                        return true;
                    }
                }
                return false;
            }

            @Override
            public void touchDragged(InputEvent event, float x, float y, int pointer){
                if(!dragging) return;

                ImageButton ghost = host.button(dragged);
                if(ghost != null && ghost.parent == overlay){
                    ghost.setPosition(ghostStartX + event.stageX - dragStartStageX,
                                      ghostStartY + event.stageY - dragStartStageY);
                }

                int next = targetIndexAt(event.stageX, event.stageY);
                if(next != dragTo){
                    int previous = dragTo;
                    dragTo = next;
                    updateMovedTargets();
                    updateDragPreview(previous);
                    host.refreshStyles();
                }
                event.stop();
            }

            @Override
            public void touchUp(InputEvent event, float x, float y, int pointer, KeyCode button){
                if(!dragging) return;
                event.stop();
                endDrag(!event.isTouchFocusCancel());
            }
        };
    }

    /** 开始拖拽: 原按钮本身成为无边框悬浮图标, 网格中改放占位格. */
    private void beginDrag(int index, ImageButton button, float stageX, float stageY){
        Seq<T> order = host.order();
        if(order == null || index < 0 || index >= order.size) return;

        dragging = true;
        dragFrom = dragTo = index;
        dragged = order.get(index);
        dragStartStageX = stageX;
        dragStartStageY = stageY;

        tmpVec.set(0f, 0f);
        button.localToStageCoordinates(tmpVec);
        overlay.stageToLocalCoordinates(tmpVec);
        ghostStartX = tmpVec.x;
        ghostStartY = tmpVec.y;
        float width = button.getWidth(), height = button.getHeight();

        // 先解除原格子的引用, 再把按钮移到覆盖层, 避免预览更新时误删悬浮按钮.
        var cells = elementCells(grid);
        if(index < cells.size && cells.get(index).get() == button){
            cells.get(index).clearElement();
        }else if(button.parent != null){
            button.remove();
        }
        overlay.clearChildren();
        button.touchable = Touchable.disabled;
        host.styleGhost(button);
        button.setBounds(ghostStartX, ghostStartY, width, height);
        overlay.addChild(button);
        overlay.validate();

        clearMoved();
        host.onDragStateChanged(dragged);
        updateDragPreview(dragFrom);
        host.refreshStyles();
    }

    /** 指针所在位置对应的目标下标, 自动计入滚动偏移. */
    private int targetIndexAt(float stageX, float stageY){
        Seq<T> order = host.order();
        if(order == null || order.size <= 1 || grid == null) return dragTo;
        var cells = elementCells(grid);
        if(cells.isEmpty()) return dragTo;

        tmpVec.set(stageX, stageY);
        grid.stageToLocalCoordinates(tmpVec);
        Element first = cells.first().get();
        if(first == null) return dragTo;
        float cellWidth = first.getWidth(), cellHeight = first.getHeight();
        if(cellWidth <= 0f || cellHeight <= 0f) return dragTo;

        int columns = host.columns();
        if(columns <= 0) return dragTo;
        float startX = first.x, top = first.y + cellHeight;
        int totalRows = (order.size + columns - 1) / columns;
        int col = Mathf.clamp((int)((tmpVec.x - startX) / cellWidth), 0, columns - 1);
        int row = Mathf.clamp((int)((top - tmpVec.y) / cellHeight), 0, totalRows - 1);
        return Mathf.clamp(row * columns + col, 0, order.size - 1);
    }

    /** 只更新拖拽位置变化区间内的格子, 避免整表重建. */
    private void updateDragPreview(int previousDragTo){
        if(grid == null || dragged == null) return;

        Seq<T> order = host.order();
        if(order == null) return;

        remaining.clear();
        for(int i = 0; i < order.size; i++){
            T item = order.get(i);
            if(item != dragged) remaining.add(item);
        }

        if(placeholder == null){
            placeholder = new Table();
            placeholder.touchable = Touchable.disabled;
        }
        if(placeholder.parent != null && placeholder.parent != grid) placeholder.remove();
        placeholder.setBackground(dragTo != dragFrom ? movedUp : null);

        var cells = elementCells(grid);
        int low = Math.max(0, Math.min(previousDragTo, dragTo));
        int high = Math.min(order.size - 1, Math.max(previousDragTo, dragTo));

        // 先清空区间内旧元素, 避免把仍挂在其他格子的按钮重复加入表格.
        for(int pos = low; pos <= high && pos < cells.size; pos++){
            cells.get(pos).clearElement();
        }
        for(int pos = low; pos <= high && pos < cells.size; pos++){
            Element target;
            if(pos == dragTo){
                target = placeholder;
            }else{
                T item = remaining.get(pos < dragTo ? pos : pos - 1);
                target = host.button(item);
            }
            if(target != null) cells.get(pos).setElement(target);
        }

        grid.invalidate();
        grid.validate();
    }

    /** 根据源下标和目标下标计算被挤动或前移的非拖拽项目. */
    private void updateMovedTargets(){
        clearMoved();
        if(!dragging || dragFrom < 0 || dragTo < 0 || dragFrom == dragTo || dragged == null) return;

        Seq<T> order = host.order();
        if(order == null) return;

        int from = Math.min(dragFrom, dragTo), to = Math.max(dragFrom, dragTo);
        for(int i = from; i <= to; i++){
            if(i == dragFrom || i >= order.size) continue;
            movedScratch.add(order.get(i));
        }
        movedHighlighter.set(movedScratch);
    }

    /** 结束拖拽, commit 为 true 时提交位置变化. */
    private void endDrag(boolean commit){
        if(!dragging) return;

        if(commit && dragFrom >= 0 && dragTo >= 0 && dragFrom != dragTo && dragged != null){
            Seq<T> order = host.order();
            if(order != null && dragFrom < order.size && dragTo < order.size){
                host.move(dragFrom, dragTo);
            }
        }

        finishDragState();
        host.onDragFinished();
    }

    /** 清理悬浮图标, 移动边框和拖拽状态. */
    private void finishDragState(){
        ImageButton button = dragged == null ? null : host.button(dragged);
        if(button != null) button.touchable = Touchable.enabled;
        overlay.clearChildren();

        dragging = false;
        dragged = null;
        dragFrom = dragTo = -1;
        clearMoved();
        host.onDragStateChanged(null);
    }

    /** 取消拖拽后把网格恢复到当前顺序. */
    private void restoreGrid(){
        if(grid == null) return;
        Seq<T> order = host.order();
        if(order == null) return;

        var cells = elementCells(grid);
        int count = Math.min(order.size, cells.size);
        for(int i = 0; i < count; i++){
            cells.get(i).clearElement();
        }
        for(int i = 0; i < count; i++){
            ImageButton button = host.button(order.get(i));
            if(button != null) cells.get(i).setElement(button);
        }

        grid.invalidate();
        grid.validate();
    }

    /** 统一读取表格中的 Element 格子, 屏蔽 Table.getCells() 的原始类型. */
    @SuppressWarnings("unchecked")
    private static Seq<Cell<Element>> elementCells(Table table){
        return (Seq<Cell<Element>>)(Seq<?>)table.getCells();
    }
}
