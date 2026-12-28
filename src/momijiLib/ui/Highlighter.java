package momijiLib.ui;

import arc.graphics.Color;
import arc.graphics.g2d.Draw;
import arc.scene.style.BaseDrawable;
import arc.scene.style.Drawable;
import arc.scene.ui.layout.Scl;
import arc.struct.ObjectSet;
import arc.struct.Seq;
import mindustry.gen.Tex;
import mindustry.graphics.Pal;
import mindustry.ui.Styles;

/**
 * 通用高亮工具.
 * <p>
 * 每个实例持有一组高亮目标和一个边框颜色. 目标判断和边框绘制分开:
 * 调用方通过 {@link #contains(Object)} 决定控件使用普通背景还是带边框背景,
 * {@link #border(Drawable)} 只负责包装背景, 不在绘制时查询目标集合.
 *
 * @author Momiji142857 (with DeepSeek)
 * @since 2026-12-25
 */
public class Highlighter<T>{
    /** 默认边框宽度, 与原版选中边框 button-select 的九宫格边宽一致. */
    public static final float defaultBorderWidth = 4f;

    /** 当前高亮目标. */
    private final ObjectSet<T> targets = new ObjectSet<>();
    /** 边框颜色. */
    private final Color color = new Color();
    /** 边框宽度. */
    private float borderWidth = defaultBorderWidth;
    /** 无原背景时复用的纯边框. */
    private Drawable borderOnly;

    public Highlighter(){
        this(Pal.accent);
    }

    public Highlighter(Color color){
        setColor(color);
    }

    /** 替换为单个目标. */
    public void set(T target){
        targets.clear();
        if(target != null) targets.add(target);
    }

    /** 用给定列表替换全部高亮目标. */
    public void set(Seq<T> targets){
        this.targets.clear();
        if(targets == null) return;

        for(int i = 0; i < targets.size; i++){
            T target = targets.get(i);
            if(target != null) this.targets.add(target);
        }
    }

    /** 清除全部高亮目标. */
    public void clear(){
        targets.clear();
    }

    /** 该目标当前是否被高亮. */
    public boolean contains(T target){
        return target != null && targets.contains(target);
    }

    /** 设置边框颜色. */
    public void setColor(Color color){
        this.color.set(color);
    }

    /** 设置边框宽度. */
    public void setBorderWidth(float borderWidth){
        this.borderWidth = borderWidth;
    }

    /** 当前边框宽度. */
    public float getBorderWidth(){
        return borderWidth;
    }

    /** 返回叠有边框的背景. 已带框的背景直接返回. */
    public Drawable border(Drawable base){
        if(base instanceof BorderDrawable) return base;

        if(base == null){
            if(borderOnly == null) borderOnly = new BorderDrawable(null, this);
            return borderOnly;
        }
        return new BorderDrawable(base, this);
    }

    /** 绘制原背景和边框. */
    private static final class BorderDrawable extends BaseDrawable{
        private final Drawable base;
        private final Highlighter<?> owner;

        BorderDrawable(Drawable base, Highlighter<?> owner){
            super(base == null ? Styles.none : base);
            this.base = base;
            this.owner = owner;
        }

        @Override
        public void draw(float x, float y, float width, float height){
            // 原背景可能改动绘制颜色, 先保存状态.
            float packed = Draw.getColorPacked();
            float alpha = Draw.getColorAlpha();

            try{
                if(base != null) base.draw(x, y, width, height);

                float thickness = Math.min(Scl.scl(owner.borderWidth), Math.min(width, height) * 0.5f);
                if(thickness <= 0f) return;

                Color color = owner.color;
                Draw.color(color.r, color.g, color.b, alpha * color.a);
                Tex.whiteui.draw(x, y, width, thickness);
                Tex.whiteui.draw(x, y + height - thickness, width, thickness);
                Tex.whiteui.draw(x, y, thickness, height);
                Tex.whiteui.draw(x + width - thickness, y, thickness, height);
            }finally{
                Draw.color(packed);
            }
        }
    }
}
