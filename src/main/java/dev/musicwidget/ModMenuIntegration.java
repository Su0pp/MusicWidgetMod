package dev.musicwidget;

import com.terraformersmc.modmenu.api.ConfigScreenFactory;
import com.terraformersmc.modmenu.api.ModMenuApi;

/**
 * Adds the settings button to this mod's entry in Mod Menu. Only Mod Menu ever loads this class
 * (it is registered under the "modmenu" entrypoint), so the mod works without Mod Menu installed.
 */
public final class ModMenuIntegration implements ModMenuApi {
	@Override
	public ConfigScreenFactory<?> getModConfigScreenFactory() {
		// The same settings screen as the K key; "Done" returns to Mod Menu.
		return parent -> new SettingsScreen(parent);
	}
}
