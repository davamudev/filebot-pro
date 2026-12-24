package dev.davamu.filebotpro.ui.theme;

import java.awt.Component;

import com.formdev.flatlaf.ui.FlatScrollPaneBorder;

/**
 * Border of lists, tables and trees that shows the focus only while the user moves with the keyboard. Installed via ScrollPane.border in FlatLaf.properties.
 */
public class AppScrollPaneBorder extends FlatScrollPaneBorder {

	@Override
	protected boolean isFocused(Component c) {
		return super.isFocused(c) && FocusVisibility.isFocusVisible();
	}
}
