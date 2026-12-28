package momijiLib;

import mindustry.mod.Mod;

/**
 * 依赖 MomijiLib 的模组入口示例类。
 * <p>
 * 注意事项：
 * <ul>
 * <li>调用 {@link LibLoad#loadContent(Mod)} 和 {@link LibLoad#init(Mod)} 时，需传入模组主类实例。</li>
 * <li>调用 {@link LibLoad#loadContent(Mod)} 前，可按需调用 {@link LibLoad#setSettingsOptions(int)} 配置要启用的功能和设置项。</li>
 * </ul>
 */
public class ModMain extends Mod{
    @Override
    public void loadContent(){
        LibLoad.setTest(false);
        LibLoad.setSettingsOptions(LibSettings.OPTION_ALL);
        momijiLib.LibLoad.loadContent(this);
    }

    @Override
    public void init(){
        momijiLib.LibLoad.init(this);
    }
}
