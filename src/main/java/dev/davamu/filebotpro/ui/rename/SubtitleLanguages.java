package dev.davamu.filebotpro.ui.rename;

import java.awt.Component;
import java.awt.Dimension;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import javax.swing.JCheckBox;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;

import com.formdev.flatlaf.util.UIScale;

import dev.davamu.filebotpro.Language;
import dev.davamu.filebotpro.ResourceManager;
import dev.davamu.filebotpro.ui.i18n.Messages;
import net.miginfocom.swing.MigLayout;

/**
 * Languages of the subtitles that are downloaded after renaming
 */
final class SubtitleLanguages {

	/**
	 * @param codes
	 *            separated by spaces, e.g. es en
	 */
	static List<Language> parse(String codes) {
		return Stream.of(codes == null ? new String[0] : codes.trim().split("\\s+")).map(Language::getLanguage).filter(Objects::nonNull).toList();
	}

	static String format(Collection<Language> languages) {
		return languages.stream().map(Language::getCode).collect(Collectors.joining(" "));
	}

	static String getNames(Collection<Language> languages) {
		return languages.stream().map(Messages::languageName).collect(Collectors.joining(", "));
	}

	/**
	 * @return the languages that the user has ticked, or null if the user has cancelled
	 */
	static List<Language> select(Component parent, List<Language> selected) {
		// selected languages first, then preferred languages, then all others
		Map<String, Language> languages = new LinkedHashMap<String, Language>();
		Stream.of(selected, Language.preferredLanguages(), Messages.sortLanguages(Language.availableLanguages())).flatMap(List::stream).forEach(it -> languages.putIfAbsent(it.getCode(), it));

		JPanel panel = new JPanel(new MigLayout("insets 4, wrap 2, gapy 4", "[pref!][grow]"));
		Map<Language, JCheckBox> options = new LinkedHashMap<Language, JCheckBox>();
		languages.forEach((code, language) -> {
			JCheckBox checkbox = new JCheckBox(Messages.languageName(language), selected.stream().anyMatch(it -> it.getCode().equals(code)));
			options.put(language, checkbox);
			panel.add(new JLabel(ResourceManager.getFlagIcon(code)));
			panel.add(checkbox);
		});

		JScrollPane scrollPane = new JScrollPane(panel);
		scrollPane.setPreferredSize(UIScale.scale(new Dimension(300, 360)));
		scrollPane.getVerticalScrollBar().setUnitIncrement(UIScale.scale(24));

		if (JOptionPane.showConfirmDialog(parent, scrollPane, "Subtitle Languages", JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE) != JOptionPane.OK_OPTION) {
			return null;
		}
		return options.entrySet().stream().filter(it -> it.getValue().isSelected()).map(Map.Entry::getKey).toList();
	}

	private SubtitleLanguages() {
		throw new UnsupportedOperationException();
	}

}
