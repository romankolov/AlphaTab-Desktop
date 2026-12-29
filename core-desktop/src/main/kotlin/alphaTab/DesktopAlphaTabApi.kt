package alphaTab

import alphaTab.platform.desktop.DesktopEnvironment
import alphaTab.platform.desktop.DesktopPlatformFacade
import alphaTab.platform.shim.PlatformBinding

/**
 * The alphaTab engine on desktop without a view of its own: it loads, lays out, renders and
 * plays scores, and the alphaTab controls display it.
 *
 * The engine outlives its hosts. Keep it where state survives recreate cycles of the UI,
 * typically in application state, and call [destroy] when it is no longer needed. Hosts attach
 * and detach as they come and go; while no host is attached the engine keeps playing and keeps
 * the layout, and the next host shows it without reloading.
 *
 * Creating the engine also initializes the desktop platform once per process: the native
 * alphaSkia library of the running OS is loaded and the bundled Bravura font registered.
 *
 * @param settings The settings of the engine, available as [settings] afterwards. The default is
 *   [ControlDefaults.createSettings], the settings of the alphaTab controls: the player enabled, with
 *   cursors, seek by tap and playback range selection.
 */
public class DesktopAlphaTabApi private constructor(
    facade: DesktopPlatformFacade<Settings>,
    settings: Settings
) : AlphaTabApiBase<Settings>(PlatformBinding(facade) { it }, settings) {
    public constructor(settings: Settings = ControlDefaults.createSettings()) : this(createFacade(), settings)

    private companion object {
        fun createFacade(): DesktopPlatformFacade<Settings> {
            DesktopEnvironment.initialize()
            return DesktopPlatformFacade()
        }
    }
}
