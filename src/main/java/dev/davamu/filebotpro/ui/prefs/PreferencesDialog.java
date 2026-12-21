package dev.davamu.filebotpro.ui.prefs;

import static dev.davamu.filebotpro.Logging.*;
import static dev.davamu.filebotpro.Settings.*;

import java.awt.BorderLayout;
import java.awt.CardLayout;
import java.awt.Dimension;
import java.awt.Window;
import java.awt.event.ActionEvent;
import java.io.File;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import java.util.logging.Level;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JPasswordField;
import javax.swing.JScrollPane;
import javax.swing.JTextField;
import javax.swing.KeyStroke;

import com.formdev.flatlaf.FlatClientProperties;

import dev.davamu.filebotpro.ApplicationFolder;
import dev.davamu.filebotpro.DataUpdate;
import dev.davamu.filebotpro.UpdateCheck;
import dev.davamu.filebotpro.UserFiles;
import dev.davamu.filebotpro.WebServices;
import dev.davamu.filebotpro.cli.TraktSync;
import dev.davamu.filebotpro.ui.AboutDialog;
import dev.davamu.filebotpro.ui.Accessibility;
import dev.davamu.filebotpro.ui.AppMenus;
import dev.davamu.filebotpro.ui.MainFrame;
import dev.davamu.filebotpro.ui.SystemPropertiesDialog;
import dev.davamu.filebotpro.ui.WelcomeDialog;
import dev.davamu.filebotpro.ui.i18n.Messages;
import dev.davamu.filebotpro.ui.theme.Accent;
import dev.davamu.filebotpro.ui.theme.Theme;
import dev.davamu.filebotpro.ui.theme.ThemeManager;
import dev.davamu.filebotpro.web.NameAssistant;
import net.miginfocom.swing.MigLayout;

/**
 * The settings of the application by section. Most of them are start options, which the application reads when it starts; the theme, the accent color and the
 * OpenSubtitles login apply at once.
 */
public class PreferencesDialog extends JDialog {

	private static final String SUBTITLES = "Subtitles";
	private static final String ADVANCED = "Advanced";
	private static final String TRAKT = "Trakt";
	private static final String HELP = "Help";

	// the item of the accent colors for a color of the user's own
	private static final String CUSTOM = "Custom";

	// true once the window is closed, so that nothing keeps waiting for a code
	private volatile boolean closed = false;

	private final PreferencesModel model;

	// what each control says now
	private final Map<Option, Supplier<String>> controls = new LinkedHashMap<Option, Supplier<String>>();

	// the control of each option, and everything that belongs to its row (label, help)
	private final Map<Option, JComponent> fields = new LinkedHashMap<Option, JComponent>();
	private final Map<Option, List<JComponent>> rows = new LinkedHashMap<Option, List<JComponent>>();

	private final JTextField loginUser = new JTextField(24);
	private final JPasswordField loginPassword = new JPasswordField(24);
	private final String[] login = WebServices.getLogin(WebServices.LOGIN_OPENSUBTITLES);

	private final JLabel message = new JLabel("Changes take effect the next time the application starts.");

	private final JComboBox<String> language = new JComboBox<String>();

	public PreferencesDialog(Window owner, PreferencesModel model) {
		super(owner, "Preferences", ModalityType.DOCUMENT_MODAL);
		this.model = model;

		List<String> names = new ArrayList<String>();

		CardLayout cards = new CardLayout();
		JPanel pages = new JPanel(cards);

		model.getSections().forEach((name, options) -> {
			// the login belongs between the lookups and the keys
			if (name.equals("API keys")) {
				names.add(SUBTITLES);
				pages.add(scroll(createSubtitlesPage()), SUBTITLES);
				names.add(TRAKT);
				pages.add(scroll(createTraktPage()), TRAKT);
			}

			JPanel page = createPage();
			if (name.equals("Appearance")) {
				addAppearance(page);
			}
			if (name.equals("API keys")) {
				addNote(page, "Keys are included for most services. A key of your own takes their place, and is stored in " + getUserApiKeysFile().getName() + " in the user data folder.");
			}
			options.forEach(option -> add(page, option));
			if (name.equals(PreferencesModel.AI)) {
				connectAssistant();
			}

			names.add(name);
			pages.add(scroll(page), name);
		});

		names.add(ADVANCED);
		pages.add(scroll(createAdvancedPage()), ADVANCED);
		names.add(HELP);
		pages.add(scroll(createHelpPage()), HELP);

		SectionList sections = new SectionList(names);
		sections.addSelectionListener(name -> cards.show(pages, name));
		sections.setSelectedIndex(0);

		JScrollPane sectionPane = new JScrollPane(sections);
		sectionPane.setBorder(BorderFactory.createEmptyBorder());
		sectionPane.setPreferredSize(new Dimension(sections.getPreferredSize().width + 8, 10));

		message.putClientProperty(FlatClientProperties.STYLE_CLASS, "secondaryText");

		JButton cancel = new JButton("Cancel");
		cancel.addActionListener(evt -> dispose());

		JButton save = new JButton("Save");
		save.putClientProperty(FlatClientProperties.STYLE_CLASS, "accent");
		save.addActionListener(evt -> save());

		JPanel buttons = new JPanel(new MigLayout("insets 10 16 12 16, fillx", "[grow][][]"));
		buttons.add(message);
		buttons.add(cancel);
		buttons.add(save);

		JPanel content = new JPanel(new BorderLayout());
		content.add(sectionPane, BorderLayout.WEST);
		content.add(pages, BorderLayout.CENTER);
		content.add(buttons, BorderLayout.SOUTH);
		content.registerKeyboardAction(evt -> dispose(), KeyStroke.getKeyStroke("ESCAPE"), JComponent.WHEN_IN_FOCUSED_WINDOW);

		setContentPane(content);
		getRootPane().setDefaultButton(save);

		// as wide as the widest page, and a fixed height: the pages scroll
		int width = Math.max(760, Math.min(content.getPreferredSize().width + 24, 1100));
		setSize(width, 600);
		setMinimumSize(new Dimension(640, 420));
		setLocationRelativeTo(owner);
	}

	private static JPanel createPage() {
		return new JPanel(new MigLayout("insets 16 20 16 20, wrap 3, fillx", "[][grow, fill][]", ""));
	}

	private static JScrollPane scroll(JPanel page) {
		JPanel top = new ScrollablePage();
		top.add(page, BorderLayout.NORTH);

		JScrollPane pane = new JScrollPane(top);
		pane.setBorder(BorderFactory.createEmptyBorder());
		pane.getVerticalScrollBar().setUnitIncrement(16);
		return pane;
	}

	/**
	 * A page is as wide as the window and only scrolls up and down
	 */
	private static class ScrollablePage extends JPanel implements javax.swing.Scrollable {

		ScrollablePage() {
			super(new BorderLayout());
		}

		@Override
		public Dimension getPreferredScrollableViewportSize() {
			return getPreferredSize();
		}

		@Override
		public int getScrollableUnitIncrement(java.awt.Rectangle visible, int orientation, int direction) {
			return 16;
		}

		@Override
		public int getScrollableBlockIncrement(java.awt.Rectangle visible, int orientation, int direction) {
			return visible.height;
		}

		@Override
		public boolean getScrollableTracksViewportWidth() {
			return true;
		}

		@Override
		public boolean getScrollableTracksViewportHeight() {
			return false;
		}
	}

	/**
	 * Text that wraps: labels only wrap at a width they are told
	 */
	private static JLabel help(String text) {
		return help(text, 380);
	}

	private static JLabel help(String text, int width) {
		JLabel label = new JLabel("<html><div style='width:" + width + "px'>" + text + "</div></html>");
		label.putClientProperty(FlatClientProperties.STYLE_CLASS, "secondaryText");
		return label;
	}

	private static void addNote(JPanel page, String text) {
		page.add(help(text, 400), "span 3, gapbottom 8");
	}

	private void add(JPanel page, Option option) {
		String value = model.get(option);

		switch (option.kind) {
		case SWITCH: {
			JCheckBox box = new JCheckBox(option.label, PreferencesModel.ON.equals(value) && isEnabledElsewhere(option));
			page.add(box, "span 3, gaptop 4");
			fields.put(option, box);
			rows.computeIfAbsent(option, k -> new ArrayList<JComponent>()).add(box);
			if (option.help != null) {
				JLabel help = help(option.help);
				page.add(help, "span 3, gapleft 24, gapbottom 4");
				rows.get(option).add(help);
			}
			controls.put(option, () -> box.isSelected() ? PreferencesModel.ON : PreferencesModel.OFF);
			break;
		}
		case CHOICE: {
			JComboBox<String> combo = new JComboBox<String>(option.names.stream().map(Messages::tr).toArray(String[]::new));
			combo.setSelectedIndex(Math.max(0, option.values.indexOf(value)));
			addField(page, option, combo, null);
			controls.put(option, () -> option.values.get(Math.max(0, combo.getSelectedIndex())));
			break;
		}
		case FILE:
		case FOLDER: {
			JTextField field = new JTextField(value);
			JButton browse = new JButton("Browse…");
			browse.addActionListener(evt -> browse(option, field, evt));
			Accessibility.name(browse, "Browse for " + option.label);
			addField(page, option, field, browse);
			controls.put(option, field::getText);
			break;
		}
		default: {
			JTextField field = new JTextField(value);
			if (option.kind == Option.Kind.API_KEY) {
				field.putClientProperty(FlatClientProperties.PLACEHOLDER_TEXT, isIncluded(option.getKey()) ? "Included key" : "No key");
			}
			addField(page, option, field, null);
			controls.put(option, field::getText);
			break;
		}
		}
	}

	private void addField(JPanel page, Option option, JComponent field, JComponent button) {
		JLabel label = new JLabel(option.label + ":");
		label.setLabelFor(field);

		List<JComponent> row = rows.computeIfAbsent(option, k -> new ArrayList<JComponent>());
		row.add(label);
		row.add(field);
		fields.put(option, field);

		// hidden rows (e.g. the key of the provider that is not chosen) leave no gap
		page.add(label, "gaptop 4, hidemode 3");
		page.add(field, (button == null ? (option.kind == Option.Kind.NUMBER || option.kind == Option.Kind.CHOICE ? "span 2, growx 0, w 160::, gaptop 4" : "span 2, gaptop 4") : "gaptop 4") + ", hidemode 3");
		if (button != null) {
			page.add(button, "gaptop 4, hidemode 3");
			row.add(button);
		}
		if (option.help != null) {
			JLabel help = help(option.help, 300);
			page.add(help, "skip 1, span 2, gapbottom 4, hidemode 3");
			row.add(help);
		}
	}

	/**
	 * Switches that have a second setting of their own outside the start options
	 */
	private static boolean isEnabledElsewhere(Option option) {
		switch (option.getKey()) {
		case "application.update":
			return UpdateCheck.isEnabled();
		case "application.data.update":
			return DataUpdate.isEnabled();
		default:
			return true;
		}
	}

	/**
	 * The assistant page shows the key of the chosen provider only, and what is used when a field is empty
	 */
	private void connectAssistant() {
		Option provider = find(NameAssistant.PROVIDER);
		if (provider == null || !(fields.get(provider) instanceof JComboBox)) {
			return;
		}

		JComboBox<?> combo = (JComboBox<?>) fields.get(provider);
		Runnable update = () -> {
			NameAssistant.Provider selected = NameAssistant.Provider.forName(provider.values.get(Math.max(0, combo.getSelectedIndex())));
			for (NameAssistant.Provider p : NameAssistant.Provider.values()) {
				Option key = find(p.keyName);
				if (key != null) {
					rows.get(key).forEach(c -> c.setVisible(p == selected));
				}
			}
			placeholder(NameAssistant.URL, selected.defaultUrl);
			placeholder(NameAssistant.MODEL, selected.defaultModel != null ? selected.defaultModel : Messages.tr("Required"));

			JComponent page = (JComponent) combo.getParent();
			page.revalidate();
			page.repaint();
		};
		combo.addActionListener(evt -> update.run());
		update.run();
	}

	private void placeholder(String key, String text) {
		Option option = find(key);
		if (option != null && fields.get(option) instanceof JTextField) {
			fields.get(option).putClientProperty(FlatClientProperties.PLACEHOLDER_TEXT, text);
		}
	}

	private Option find(String key) {
		return fields.keySet().stream().filter(o -> o.getKey().equals(key)).findFirst().orElse(null);
	}

	/**
	 * Keys that are part of the application are not shown, only that there is one
	 */
	private static boolean isIncluded(String name) {
		try {
			String key = getApiKey(name);
			return key != null && !key.isBlank();
		} catch (Exception e) {
			return false;
		}
	}

	private void browse(Option option, JTextField field, ActionEvent evt) {
		File current = field.getText().isBlank() ? null : new File(field.getText().trim());
		boolean folder = option.kind == Option.Kind.FOLDER;

		List<File> selection = UserFiles.showLoadDialogSelectFiles(folder, false, current, null, option.label, evt);
		if (selection != null && !selection.isEmpty()) {
			field.setText(selection.get(0).getPath());
		}
	}

	/**
	 * Theme and accent color are kept with the window settings and change at once
	 */
	private void addAppearance(JPanel page) {
		JComboBox<Theme> theme = new JComboBox<Theme>(Theme.values());
		theme.setSelectedItem(ThemeManager.getTheme());
		theme.setRenderer((list, value, index, selected, focus) -> new javax.swing.DefaultListCellRenderer().getListCellRendererComponent(list, value == null ? "" : Messages.tr(value.getLabel()), index, selected, focus));
		theme.addActionListener(evt -> ThemeManager.setTheme((Theme) theme.getSelectedItem()));

		// the accents, or any color as #RRGGBB
		List<Object> accents = new ArrayList<Object>(List.of(Accent.values()));
		accents.add(CUSTOM);
		JComboBox<Object> accent = new JComboBox<Object>(accents.toArray());
		accent.setSelectedItem(ThemeManager.getAccent() != null ? ThemeManager.getAccent() : CUSTOM);
		accent.setRenderer((list, value, index, selected, focus) -> {
			String name = value instanceof Accent ? ((Accent) value).name() : "Custom";
			JLabel label = (JLabel) new javax.swing.DefaultListCellRenderer().getListCellRendererComponent(list, Messages.tr(name), index, selected, focus);
			label.setIcon(new AppMenus.AccentIcon(value instanceof Accent ? ((Accent) value).getColor() : ThemeManager.getAccentColor()));
			return label;
		});

		// the color as it was chosen: a light one is shown darker on screen
		java.util.function.Supplier<String> chosen = () -> Accent.hex(ThemeManager.getCustomAccent() != null ? ThemeManager.getCustomAccent() : ThemeManager.getAccentColor());
		JTextField hex = new JTextField(chosen.get(), 8);
		hex.putClientProperty(FlatClientProperties.PLACEHOLDER_TEXT, "#RRGGBB");
		Accessibility.name(hex, "Accent color as #RRGGBB");

		JButton choose = new JButton("Choose…");
		Accessibility.name(choose, "Choose the accent color");

		boolean[] updating = { false };
		Runnable showCurrent = () -> {
			updating[0] = true;
			accent.setSelectedItem(ThemeManager.getAccent() != null ? ThemeManager.getAccent() : CUSTOM);
			hex.setText(chosen.get());
			hex.putClientProperty(FlatClientProperties.OUTLINE, null);
			updating[0] = false;
		};
		java.util.function.Consumer<java.awt.Color> custom = color -> {
			ThemeManager.setCustomAccent(color);
			showCurrent.run();
		};
		Runnable pick = () -> {
			java.awt.Color color = javax.swing.JColorChooser.showDialog(this, Messages.tr("Accent color"), Accent.parse(chosen.get()));
			if (color != null) {
				custom.accept(color);
			} else {
				showCurrent.run();
			}
		};

		accent.addActionListener(evt -> {
			if (updating[0]) {
				return;
			}
			if (accent.getSelectedItem() instanceof Accent) {
				ThemeManager.setAccent((Accent) accent.getSelectedItem());
				showCurrent.run();
			} else {
				javax.swing.SwingUtilities.invokeLater(pick);
			}
		});
		choose.addActionListener(evt -> pick.run());

		Runnable typed = () -> {
			java.awt.Color color = Accent.parse(hex.getText());
			if (color != null) {
				custom.accept(color);
			} else {
				hex.putClientProperty(FlatClientProperties.OUTLINE, FlatClientProperties.OUTLINE_ERROR);
			}
		};
		hex.addActionListener(evt -> typed.run());
		hex.addFocusListener(new java.awt.event.FocusAdapter() {

			@Override
			public void focusLost(java.awt.event.FocusEvent e) {
				if (!hex.getText().trim().equalsIgnoreCase(chosen.get())) {
					typed.run();
				}
			}
		});

		JLabel themeLabel = new JLabel("Theme:");
		themeLabel.setLabelFor(theme);
		page.add(themeLabel);
		page.add(theme, "span 2, growx 0, w 160::");

		JLabel accentLabel = new JLabel("Accent color:");
		accentLabel.setLabelFor(accent);
		page.add(accentLabel, "gaptop 4");
		JPanel accentRow = new JPanel(new MigLayout("insets 0", "[160::][][]"));
		accentRow.setOpaque(false);
		accentRow.add(accent, "growx");
		accentRow.add(hex, "gapleft 8");
		accentRow.add(choose);
		page.add(accentRow, "span 2, growx 0, gaptop 4");
		page.add(help("Theme and accent color change at once. Any color works: type it as #RRGGBB or choose it, and it is made darker if white text on it would be hard to read.", 300), "skip 1, span 2, gapbottom 8");

		// the language of the interface is read when the application starts
		String[] codes = { "", "en", "es" };
		language.setModel(new javax.swing.DefaultComboBoxModel<String>(new String[] { Messages.tr("System"), "English", "Español" }));
		language.setSelectedIndex(Math.max(0, List.of(codes).indexOf(Messages.getPreference())));

		JLabel languageLabel = new JLabel("Language:");
		languageLabel.setLabelFor(language);
		page.add(languageLabel);
		page.add(language, "span 2, growx 0, w 160::");
		page.add(help("The language changes the next time the application starts.", 300), "skip 1, span 2, gapbottom 8");
	}

	private JPanel createSubtitlesPage() {
		JPanel page = createPage();
		addNote(page, "Subtitles are found and downloaded without an account, five a day. With your OpenSubtitles.com account, downloads use your own allowance.");

		loginUser.setText(login[0]);
		loginPassword.setText(login[1]);

		JLabel user = new JLabel("User name:");
		user.setLabelFor(loginUser);
		page.add(user);
		page.add(loginUser, "span 2, growx 0, w 240::");

		JLabel password = new JLabel("Password:");
		password.setLabelFor(loginPassword);
		page.add(password, "gaptop 4");
		page.add(loginPassword, "span 2, growx 0, w 240::, gaptop 4");
		page.add(help("Leave both empty to log out. The login applies at once.", 300), "skip 1, span 2");
		return page;
	}

	/**
	 * Trakt: the user signs in with a code that is entered at trakt.tv, which applies at once
	 */
	private JPanel createTraktPage() {
		JPanel page = createPage();
		addNote(page, "With your Trakt account, the movies and episodes you rename can be added to your collection: Trakt in the Attributes tool of the Filter panel, or --apply trakt on the command line.");

		JLabel status = new JLabel();
		JLabel code = new JLabel();
		code.putClientProperty(FlatClientProperties.STYLE_CLASS, "h2");
		JButton connect = new JButton();

		Runnable refresh = () -> {
			String user = WebServices.getTraktUser();
			boolean signedIn = WebServices.getTraktSession() != null;
			status.setText(signedIn ? "Signed in as " + (user == null || user.isEmpty() ? "your account" : user) : WebServices.Trakt.hasClientId() ? "Not signed in" : "No Trakt client id: add trakt.id under API keys");
			connect.setText(signedIn ? "Sign out" : "Sign in…");
			connect.setEnabled(signedIn || WebServices.Trakt.hasClientId());
			code.setText("");
		};

		connect.addActionListener(evt -> {
			if (WebServices.getTraktSession() != null) {
				TraktSync.signOut();
				refresh.run();
				return;
			}

			connect.setEnabled(false);
			status.setText("Asking Trakt for a code…");

			Thread worker = new Thread(() -> {
				try {
					String user = TraktSync.signIn(device -> javax.swing.SwingUtilities.invokeLater(() -> {
						status.setText("Enter this code at " + device.verificationUrl);
						code.setText(device.userCode);
						try {
							java.awt.Desktop.getDesktop().browse(java.net.URI.create(device.verificationUrl));
						} catch (Exception e) {
							// the address is on screen
						}
					}), () -> closed);

					javax.swing.SwingUtilities.invokeLater(() -> {
						refresh.run();
						if (user != null) {
							log.info("Signed in to Trakt");
						}
					});
				} catch (Exception e) {
					debug.log(Level.WARNING, e, e::toString);
					javax.swing.SwingUtilities.invokeLater(() -> {
						refresh.run();
						status.setText(e.getMessage() == null ? e.toString() : e.getMessage());
					});
				}
			}, "Trakt sign in");
			worker.setDaemon(true);
			worker.start();
		});

		page.add(status, "span 3");
		page.add(code, "span 3, gaptop 4");
		page.add(connect, "span 3, growx 0, gaptop 8");

		refresh.run();
		return page;
	}

	@Override
	public void dispose() {
		closed = true;
		super.dispose();
	}

	private JPanel createAdvancedPage() {
		JPanel page = createPage();
		addNote(page, "The settings of this window are start options, kept in " + SystemPropertiesDialog.FILE_NAME + " in the user data folder together with any other option you add there by hand. Save your changes before you edit the file.");

		JButton edit = new JButton("Edit " + SystemPropertiesDialog.FILE_NAME + "…");
		edit.addActionListener(evt -> {
			dispose();
			SystemPropertiesDialog.show(getOwner());
		});
		page.add(edit, "span 3, growx 0");

		JButton folder = new JButton("Open user data folder");
		folder.addActionListener(evt -> UserFiles.revealFiles(List.of(ApplicationFolder.AppData.get())));
		page.add(folder, "span 3, growx 0, gaptop 4");

		// user data and reports
		addHeading(page, "Data");
		addNote(page, "A backup of the settings, presets and rename history, and a report with the versions and recent logs for bug reports.");
		page.add(button("Save diagnostic report…", AppMenus::saveDiagnostics), "span 3, growx 0");
		page.add(button("Export user data…", AppMenus::exportUserData), "span 3, growx 0, gaptop 4");
		page.add(button("Restore user data…", AppMenus::restoreUserData), "span 3, growx 0, gaptop 4");

		JButton tool = AppMenus.createCommandLineToolButton();
		if (tool != null) {
			page.add(tool, "span 3, growx 0, gaptop 4");
		}
		return page;
	}

	/**
	 * What the Help menu used to hold: the documentation and the other windows of the application
	 */
	private JPanel createHelpPage() {
		JPanel page = createPage();

		addHeading(page, "Documentation");
		page.add(link("Getting Started", "link.intro"), "span 3, growx 0");
		page.add(link("Format Expressions", "link.format"), "span 3, growx 0");
		page.add(link("FAQ", "link.faq"), "span 3, growx 0");
		page.add(link("Troubleshooting", "link.help"), "span 3, growx 0");

		addHeading(page, "Windows");
		Window owner = getOwner();
		if (owner instanceof MainFrame) {
			page.add(button("Command palette…", "Ctrl+K", evt -> {
				dispose();
				((MainFrame) owner).showCommandPalette();
			}), "span 3, growx 0");
		}
		page.add(button("Watch folders…", "Ctrl+Shift+W", evt -> {
			dispose();
			dev.davamu.filebotpro.ui.watch.WatchFoldersDialog.showDialog(owner);
		}), "span 3, growx 0, gaptop 4");
		page.add(button("Show welcome screen", evt -> WelcomeDialog.showWelcome(this)), "span 3, growx 0, gaptop 4");
		page.add(button("About " + getApplicationName(), evt -> AboutDialog.showAbout(this)), "span 3, growx 0, gaptop 4");
		return page;
	}

	private static void addHeading(JPanel page, String text) {
		JLabel heading = new JLabel(text);
		heading.putClientProperty(FlatClientProperties.STYLE_CLASS, "h4");
		page.add(heading, "span 3, gaptop 14, gapbottom 4");
	}

	private static JButton button(String text, java.awt.event.ActionListener action) {
		JButton button = new JButton(text);
		button.addActionListener(action);
		return button;
	}

	private static JButton button(String text, String shortcut, java.awt.event.ActionListener action) {
		JButton button = button(text, action);
		String key = com.sun.jna.Platform.isMac() ? shortcut.replace("Ctrl+", "⌘").replace("Shift+", "⇧") : shortcut;
		button.setToolTipText(key);
		return button;
	}

	private static JButton link(String text, String property) {
		JButton link = new JButton(text, dev.davamu.filebotpro.ResourceManager.getIcon("action.open"));
		link.putClientProperty(FlatClientProperties.STYLE_CLASS, "ghost");
		link.setHorizontalAlignment(javax.swing.SwingConstants.LEFT);
		link.addActionListener(evt -> dev.davamu.filebotpro.util.ui.SwingUI.openURI(getApplicationProperty(property)));
		return link;
	}

	private void save() {
		controls.forEach((option, value) -> model.set(option, value.get()));

		String error = model.validate();
		if (error != null) {
			showError(error);
			return;
		}

		// login first: it is checked, and nothing is saved if it cannot be
		String user = loginUser.getText().trim();
		String password = new String(loginPassword.getPassword());
		boolean loginChanged = !user.equals(login[0]) || !password.equals(login[1]);

		if (loginChanged && user.isEmpty() != password.isEmpty()) {
			showError("OpenSubtitles: user name and password go together");
			return;
		}

		try {
			boolean changed = model.isChanged();
			model.save();

			// the switches of the old Help menu, kept with the window settings
			syncSwitch("application.update", UpdateCheck::setEnabled);
			syncSwitch("application.data.update", DataUpdate::setEnabled);

			String code = new String[] { "", "en", "es" }[Math.max(0, language.getSelectedIndex())];
			if (!code.equals(Messages.getPreference())) {
				Messages.setPreference(code);
				changed = true;
			}

			if (loginChanged) {
				WebServices.setLogin(WebServices.LOGIN_OPENSUBTITLES, user, password);
			}

			if (changed) {
				log.info("Preferences saved. Restart the application to apply them.");
			} else if (loginChanged) {
				log.info(user.isEmpty() ? "Logged out of OpenSubtitles." : "OpenSubtitles login saved.");
			}
			dispose();
		} catch (Exception e) {
			debug.log(Level.WARNING, e, e::toString);
			showError(e.getMessage() == null ? e.toString() : e.getMessage());
		}
	}

	private void syncSwitch(String key, java.util.function.Consumer<Boolean> setEnabled) {
		Option option = find(key);
		if (option != null) {
			setEnabled.accept(PreferencesModel.ON.equals(controls.get(option).get()));
		}
	}

	private void showError(String error) {
		message.putClientProperty(FlatClientProperties.STYLE_CLASS, null);
		message.putClientProperty(FlatClientProperties.STYLE, "foreground: $App.error");
		message.setText(error);
	}

	public static void showDialog(Window owner) {
		try {
			new PreferencesDialog(owner, new PreferencesModel(ApplicationFolder.AppData.resolve(SystemPropertiesDialog.FILE_NAME), getUserApiKeysFile())).setVisible(true);
		} catch (Exception e) {
			log.log(Level.WARNING, e, () -> "Failed to open the preferences: " + e.getMessage());
		}
	}

	public List<String> getSectionNames() {
		List<String> names = new ArrayList<String>(model.getSections().keySet());
		names.add(names.indexOf("API keys"), SUBTITLES);
		names.add(names.indexOf("API keys"), TRAKT);
		names.add(ADVANCED);
		names.add(HELP);
		return names;
	}

}
