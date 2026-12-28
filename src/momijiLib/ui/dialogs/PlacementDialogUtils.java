package momijiLib.ui.dialogs;

import arc.scene.style.Drawable;
import arc.scene.style.TextureRegionDrawable;
import arc.scene.ui.ImageButton;
import arc.struct.ObjectMap;
import mindustry.gen.Icon;
import mindustry.gen.Tex;
import mindustry.ui.Styles;
import mindustry.world.Block;

import java.util.Locale;

/**
 * 建造菜单两个设置对话框共用的方块按钮与搜索工具.
 *
 * @author Momiji142857 (with DeepSeek)
 * @since 2026-12-28
 */
final class PlacementDialogUtils{
    private PlacementDialogUtils(){
    }

    /** 方块显示名称, 缺失时退回内部名. */
    static String displayName(Block block){
        return block.localizedName == null ? block.name : block.localizedName;
    }

    /** 转小写, 去首尾空白并压缩连续空格. */
    static String normalizeSearch(String value){
        String text = value.trim().toLowerCase(Locale.ROOT);
        StringBuilder result = new StringBuilder(text.length());
        boolean lastSpace = false;

        for(int i = 0; i < text.length(); i++){
            char c = text.charAt(i);
            if(c == ' '){
                if(!lastSpace && !result.isEmpty()) result.append(' ');
                lastSpace = true;
            }else{
                result.append(c);
                lastSpace = false;
            }
        }

        if(!result.isEmpty() && result.charAt(result.length() - 1) == ' '){
            result.setLength(result.length() - 1);
        }
        return result.toString();
    }

    /** 是否命中搜索词. query 须已规范化, 空串视为命中. */
    static boolean matchesSearch(ObjectMap<Block, String> cache, Block block, String query){
        if(query.isEmpty()) return true;

        String text = cache.get(block);
        if(text == null){
            text = displayName(block).toLowerCase(Locale.ROOT) + '\0' + block.name.toLowerCase(Locale.ROOT);
            cache.put(block, text);
        }
        return text.contains(query);
    }

    /** 按方块图标创建按钮, 缺失图标时使用取消图标. */
    static ImageButton createBlockButton(Block block, float iconSize){
        ImageButton button;
        var region = block.uiIcon;
        if(region != null && region.found()){
            button = new ImageButton(Tex.whiteui, Styles.clearNonei);
            button.getStyle().imageUp = new TextureRegionDrawable(region);
        }else{
            button = new ImageButton(Icon.cancel, Styles.clearNonei);
        }

        button.resizeImage(iconSize);
        return button;
    }

    /** 替换方块按钮的正常, 悬停和按下背景. */
    static void setBlockBackground(ImageButton button, Drawable up, Drawable over, Drawable down){
        var style = button.getStyle();
        style.up = up;
        style.over = over;
        style.down = down;
    }
}
