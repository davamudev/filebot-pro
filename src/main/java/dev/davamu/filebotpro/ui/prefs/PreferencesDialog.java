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
import javax.swing.DefaultListModel;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JPanel;
import javax.swing.JPasswordField;
import javax.swing.JScrollPane;
import javax.swing.JTextField;
import javax.swing.KeyStroke;
import javax.swing.ListSelectionModel;

import com.formdev.flatlaf.FlatClientProperties;

import dev.davamu.filebotpro.ApplicationFolder;
import dev.davamu.filebotpro.UserFiles;
import dev.davamu.filebotpro.WebServices;
import dev.davamu.filebotpro.cli.TraktSync;
import dev.davamu.filebotpro.ui.Accessibility;
import dev.davamu.filebotpro.ui.SystemPropertiesDialog;
import dev.davamu.filebotpro.ui.i18n.Messages;
import dev.davamu.filebotpro.ui.theme.Accent;
import dev.davamu.filebotpro.ui.theme.Theme;
import dev.davamu.filebotpro.ui.theme.ThemeManager;
import net.miginfocom.swing.MigLayout;

/**
 * The settings of the application by section. Most of them are start options, which the application reads when it starts; the theme, the accent color and the
 * OpenSubtitles login apply at once.
 */
public class PreferencesDialog extends JDialog {

	private static final String SUBTITLES = "Subtitles";
	private static final String ADVANCED = "Advanced";
	private static final String TRAKT = "Trakt";

	// true once the window is closed, so that nothing keeps waiting for a code
	private volatile boolean closed = false;

	private final PreferencesModel model;

	// what each control says now
	private final Map<Option, Supplier<String>> controls = new LinkedHashMap<Option, Supplier<String>>();

	private final JTextField loginUser = new JTextField(24);
	private final JPasswordField loginPassword = new JPasswordField(24);
	private final String[] login = WebServices.getLogin(WebServices.LOGIN_OPENSUBTITLES);

	private final JLabel message = new JLabel("Changes take effect the next time the application starts.");

	private final JComboBox<String> language = new JComboBox<String>();

	public PreferencesDialog(Window owner, PreferencesModel model) {
		super(owner, "Preferences", ModalityType.DOCUMENT_MODAL);
		this.model = model;

		DefaultListModel<String> names = new DefaultListModel<String>();
		JList<String> sections = new JList<String>(names);
		sections.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
		sections.setFixedCellHeight(30);
		sections.setBorder(BorderFactory.createEmptyBorder(8, 8, 8, 8));
		sections.putClientProperty(FlatClientProperties.STYLE, "selectionArc: 8");
		sections.setCellRenderer((list, value, index, selected, focus) -> new javax.swing.DefaultListCellRenderer().getListCellRendererComponent(list, Messages.tr("Preferences", value), index, selected, focus));
		Accessibility.name(sections, "Sections");

		CardLayout cards = new CardLayout();
		JPanel pages = new JPanel(cards);

		model.getSections().forEach((name, options) -> {
			// the login belongs between the lookups and the keys
			if (name.equals("API keys")) {
				names.addElement(SUBTITLES);
				pages.add(scroll(createSubtitlesPage()), SUBTITLES);
				names.addElement(TRAKT);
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

			names.addElement(name);
			pages.add(scroll(page), name);
		});

		names.addElement(ADVANCED);
		pages.add(scroll(createAdvancedPage()), ADVANCED);

		sections.addListSelectionListener(evt -> {
			if (sections.getSelectedValue() != null) {
				cards.show(pages, sections.getSelectedValue());
			}
		});
		sections.setSelectedIndex(0);

		JScrollPane sectionPane = new JScrollPane(sections);
		sectionPane.setBorder(BorderFactory.createEmptyBorder());
		sectionPane.setPreferredSize(new Dimension(150, 10));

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
		setSize(760, 560);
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
			JCheckBox box = new JCheckBox(option.label, PreferencesModel.ON.equals(value));
			page.add(box, "span 3, gaptop 4");
			if (option.help != null) {
				page.add(help(option.help), "span 3, gapleft 24, gapbottom 4");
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

	private static void addField(JPanel page, Option option, JComponent field, JComponent button) {
		JLabel label = new JLabel(option.label + ":");
		label.setLabelFor(field);

		page.add(label, "gaptop 4");
		page.add(field, button == null ? (option.kind == Option.Kind.NUMBER || option.kind == Option.Kind.CHOICE ? "span 2, growx 0, w 160::, gaptop 4" : "span 2, gaptop 4") : "gaptop 4");
		if (button != null) {
			page.add(button, "gaptop 4");
		}
		if (option.help != null) {
			page.add(help(option.help, 300), "skip 1, span 2, gapbottom 4");
		}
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

		JComboBox<Accent> accent = new JComboBox<Accent>(Accent.values());
		accent.setSelectedItem(ThemeManager.getAccent());
		accent.setRenderer((list, value, index, selected, focus) -> new javax.swing.DefaultListCellRenderer().getListCellRendererComponent(list, value == null ? "" : Messages.tr(value.name()), index, selected, focus));
		accent.addActionListener(evt -> ThemeManager.setAccent((Accent) accent.getSelectedItem()));

		JLabel themeLabel = new JLabel("Theme:");
		themeLabel.setLabelFor(theme);
		page.add(themeLabel);
		page.add(theme, "span 2, growx 0, w 160::");

		JLabel accentLabel = new JLabel("Accent color:");
		accentLabel.setLabelFor(accent);
		page.add(accentLabel, "gaptop 4");
		page.add(accent, "span 2, growx 0, w 160::, gaptop 4");
		page.add(help("Theme and accent color change at once.", 300), "skip 1, span 2, gapbottom 8");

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
		return page;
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
		return names;
	}

}
