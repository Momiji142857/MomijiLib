package momijiLib.ui.fragments;

import arc.Core;
import arc.graphics.g2d.Draw;
import arc.scene.style.BaseDrawable;
import arc.scene.style.Drawable;
import arc.scene.ui.layout.Scl;
import mindustry.gen.Tex;
import mindustry.graphics.Pal;
import mindustry.ui.Styles;
import mindustry.world.Block;

import static mindustry.Vars.*;

/**
 * 强制隐藏和排序界面共用的建筑高亮工具.
 * <p>
 * 两个界面都通过 {@link #highlightedBlock()} 读取当前建造菜单选中的方块,
 * 高亮开关关闭或没有选中方块时返回 null.
 *
 * @author Momiji142857 (with DeepSeek)
 * @see PlacementConfig
 * @since 2026-12-16
 */
public class PlacementHighlight{
    /** 两个自定义界面中是否高亮目标建筑的设置键. */
    public static final String highlightKey = "momiji-lib-highlight-selected";

    /** 高亮边框宽度 (未缩放 UI 单位). */
    private static final float borderWidth = 2f;

    private PlacementHighlight(){
    }

    /**
     * 取得当前界面应高亮的建筑.
     * 开关关闭或当前建造菜单没有选中方块时返回 null.
     */
    public static Block highlightedBlock(){
        if(Core.settings == null || !Core.settings.getBool(highlightKey, true)) return null;
        return control.input == null ? null : control.input.block;
    }

    /** 给任意背景叠加统一的 accent 边框; 传入 null 时只绘制边框. */
    public static Drawable accentBorder(Drawable base){
        return new AccentBorderDrawable(base);
    }

    /** 先画原背景, 再在外圈叠加 accent 边框. */
    private static class AccentBorderDrawable extends BaseDrawable{
        private final Drawable base;

        AccentBorderDrawable(Drawable base){
            super(base == null ? Styles.none : base);
            this.base = base;
        }

        @Override
        public void draw(float x, float y, float width, float height){
            if(base != null){
                base.draw(x, y, width, height);
            }

            float border = Scl.scl(borderWidth);
            Draw.color(Pal.accent);
            Tex.whiteui.draw(x, y, width, border);
            Tex.whiteui.draw(x, y + height - border, width, border);
            Tex.whiteui.draw(x, y, border, height);
            Tex.whiteui.draw(x + width - border, y, border, height);
            Draw.color();
        }
    }
}
