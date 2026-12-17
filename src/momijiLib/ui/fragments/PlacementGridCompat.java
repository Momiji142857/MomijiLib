package momijiLib.ui.fragments;

import arc.Core;
import arc.Events;
import arc.input.KeyBind;
import arc.struct.ObjectMap;
import arc.struct.Seq;
import arc.util.Log;
import arc.util.Reflect;
import mindustry.Vars;
import mindustry.game.EventType.Trigger;
import mindustry.input.Binding;
import mindustry.type.Category;
import mindustry.ui.fragments.PlacementFragment;
import mindustry.world.Block;

/**
 * X 端建筑选择框可调行列数时的方向键兼容.
 * <p>
 * X 端允许修改建筑选择框的列数和行数, 但原版方向键选择建筑时仍按固定 4 列计算下标,
 * 列数改变后上下移动会错位. 左右移动只按相邻下标走, 不依赖列数; 这里只在 X 端列数不是 4 时
 * 接管上下方向键, 按实际列数计算下标. 行数只影响可视区域, 不需要参与计算.
 * <p>
 * 接管方式是把 {@code PlacementFragment.blockSelect} 中的上下方向键绑定临时换成空绑定,
 * 让原版按 4 列计算的分支不再触发, 然后由本类读取原版 {@code Binding.blockSelectUp/Down} 处理;
 * 左右方向键和数字键组合仍由原版处理.
 *
 * @author Momiji142857 (with DeepSeek)
 * @see PlacementHook
 * @since 2026-12-16
 */
public class PlacementGridCompat{
    /** X 端建筑选择框列数设置的键名. */
    private static final String widthKey = "gameUI.itemSelectionWidth";
    /** 原版建筑选择框的列数. */
    private static final int vanillaWidth = 4;

    private static final int directionUp = 0, directionDown = 1;

    /** 当前接管的 PlacementFragment; null 表示未接管. */
    private static PlacementFragment hookedFragment;
    /** 上下方向键在 blockSelect 中的下标. */
    private static int[] directionIndices;
    /** 接管前的上下方向键绑定. */
    private static KeyBind[] originalBindings;
    /** 替换进 blockSelect 的空绑定, 上下方向共用一个. */
    private static KeyBind noopBinding;
    /** 安装失败时只记录一次日志. */
    private static boolean failedLogged;

    private PlacementGridCompat(){
    }

    /** 注册逐帧兼容检查; 未安装 X 时不做任何事. */
    public static void load(){
        if(Vars.mods == null || Vars.mods.locateMod("mindustryx") == null) return;
        Events.run(Trigger.update, PlacementGridCompat::update);
    }

    private static void update(){
        if(Vars.headless || Vars.ui == null || Vars.ui.hudfrag == null || Vars.control == null
            || Vars.control.input == null || Core.settings == null){
            restore();
            return;
        }

        PlacementFragment fragment = Vars.ui.hudfrag.blockfrag;
        if(fragment == null){
            restore();
            return;
        }

        int columns = Math.max(1, Core.settings.getInt(widthKey, vanillaWidth));
        if(columns == vanillaWidth){
            restore();
            return;
        }

        if(hookedFragment != fragment){
            restore();
            install(fragment);
        }
        if(hookedFragment != fragment) return;

        if(!Vars.ui.hudfrag.shown() || Vars.control.input.commandMode) return;
        if((Vars.ui.chatfrag != null && Vars.ui.chatfrag.shown())
            || (Vars.ui.consolefrag != null && Vars.ui.consolefrag.shown())
            || Core.scene.hasKeyboard()) return;

        int direction;
        if(Core.input.keyTap(Binding.blockSelectUp)){
            direction = directionUp;
        }else if(Core.input.keyTap(Binding.blockSelectDown)){
            direction = directionDown;
        }else{
            return;
        }

        navigate(fragment, direction, columns);
    }

    /** 把 PlacementFragment 的上下方向键绑定换成空绑定; 找不到绑定时不接管. */
    private static void install(PlacementFragment fragment){
        KeyBind[] blockSelect = getBlockSelect(fragment);
        if(blockSelect == null){
            warnFailed();
            return;
        }

        KeyBind[] directions = {
            Binding.blockSelectUp, Binding.blockSelectDown
        };
        int[] indices = new int[directions.length];
        for(int i = 0; i < directions.length; i++){
            int index = -1;
            for(int j = 0; j < blockSelect.length; j++){
                if(blockSelect[j] == directions[i]){
                    index = j;
                    break;
                }
            }
            if(index < 0){
                warnFailed();
                return;
            }
            indices[i] = index;
        }

        if(noopBinding == null){
            noopBinding = new NoopKeyBind();
        }

        KeyBind[] originals = new KeyBind[directions.length];
        for(int i = 0; i < indices.length; i++){
            originals[i] = blockSelect[indices[i]];
            blockSelect[indices[i]] = noopBinding;
        }

        hookedFragment = fragment;
        directionIndices = indices;
        originalBindings = originals;
    }

    /** 还原仍由本类替换的上下方向键绑定. */
    private static void restore(){
        if(hookedFragment == null) return;

        KeyBind[] blockSelect = getBlockSelect(hookedFragment);
        if(blockSelect != null && directionIndices != null && originalBindings != null && noopBinding != null){
            for(int i = 0; i < directionIndices.length; i++){
                int index = directionIndices[i];
                if(index >= 0 && index < blockSelect.length && blockSelect[index] == noopBinding){
                    blockSelect[index] = originalBindings[i];
                }
            }
        }

        hookedFragment = null;
        directionIndices = null;
        originalBindings = null;
    }

    /**
     * 按实际列数移动当前分类中选中的方块.
     * 上下移动的公式沿用原版, 仅把固定的 4 换成实际列数.
     */
    private static void navigate(PlacementFragment fragment, int direction, int columns){
        Category category = fragment.currentCategory;
        Seq<Block> blocks = getBlocks(fragment, category);
        if(blocks == null || blocks.isEmpty()) return;

        Block currentBlock = getSelectedBlock(fragment, category);
        int index = -1;
        for(int i = 0; i < blocks.size; i++){
            if(blocks.get(i) == currentBlock){
                index = i;
                break;
            }
        }
        if(index < 0) return;

        int next;
        if(direction == directionUp){
            next = index >= columns ? index - columns : blocks.size - blocks.size % columns + index;
            next -= next < blocks.size ? 0 : columns;
        }else{
            next = index < blocks.size - columns ? index + columns : index % columns;
        }
        if(next < 0 || next >= blocks.size) return;

        Block selected = blocks.get(next);
        Vars.control.input.block = selected;

        ObjectMap<Category, Block> selectedBlocks = getSelectedBlocks(fragment);
        if(selectedBlocks != null){
            selectedBlocks.put(category, selected);
        }
    }

    private static KeyBind[] getBlockSelect(PlacementFragment fragment){
        try{
            Object value = Reflect.get(PlacementFragment.class, fragment, "blockSelect");
            return value instanceof KeyBind[] ? (KeyBind[])value : null;
        }catch(RuntimeException e){
            return null;
        }
    }

    @SuppressWarnings("unchecked")
    private static Seq<Block> getBlocks(PlacementFragment fragment, Category category){
        try{
            Object value = Reflect.invoke(PlacementFragment.class, fragment, "getUnlockedByCategory",
                new Object[]{category}, Category.class);
            return value instanceof Seq ? (Seq<Block>)value : null;
        }catch(RuntimeException e){
            return null;
        }
    }

    private static Block getSelectedBlock(PlacementFragment fragment, Category category){
        try{
            Object value = Reflect.invoke(PlacementFragment.class, fragment, "getSelectedBlock",
                new Object[]{category}, Category.class);
            return value instanceof Block ? (Block)value : null;
        }catch(RuntimeException e){
            return null;
        }
    }

    @SuppressWarnings("unchecked")
    private static ObjectMap<Category, Block> getSelectedBlocks(PlacementFragment fragment){
        try{
            Object value = Reflect.get(PlacementFragment.class, fragment, "selectedBlocks");
            return value instanceof ObjectMap ? (ObjectMap<Category, Block>)value : null;
        }catch(RuntimeException e){
            return null;
        }
    }

    /** 安装失败时只记录一次日志. */
    private static void warnFailed(){
        if(failedLogged) return;
        failedLogged = true;
        String fallback = "Failed to apply MindustryX build grid navigation compatibility";
        String message = Core.bundle == null ? fallback : Core.bundle.get("log.momiji-lib.x-grid-nav-failed", fallback);
        Log.warn("[MomijiLib] " + message);
    }

    /** 不绑定任何按键的 KeyBind; 构造时把自己从全局按键列表移除. */
    private static class NoopKeyBind extends KeyBind{
        NoopKeyBind(){
            super("momiji-lib-grid-noop", null, null);
            all.remove(this);
            value = new KeyBind.Axis(null);
        }
    }
}
