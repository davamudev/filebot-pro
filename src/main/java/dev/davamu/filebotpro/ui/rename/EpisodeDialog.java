package dev.davamu.filebotpro.ui.rename;

import static java.awt.event.KeyEvent.*;
import static java.util.stream.Collectors.*;
import static javax.swing.KeyStroke.*;
import static dev.davamu.filebotpro.util.ui.SwingUI.*;

import java.awt.Component;
import java.util.List;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import javax.swing.JCheckBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;

import dev.davamu.filebotpro.ui.Accessibility;
import dev.davamu.filebotpro.ui.SelectDialog;
import dev.davamu.filebotpro.ui.WindowFit;
import dev.davamu.filebotpro.ui.i18n.Messages;
import dev.davamu.filebotpro.ui.i18n.Translator;
import dev.davamu.filebotpro.util.ui.DefaultFancyListCellRenderer;
import dev.davamu.filebotpro.web.Episode;
import net.miginfocom.swing.MigLayout;

/**
 * Pick the episode of a file from the list of its series, by number or by title
 */
class EpisodeDialog extends SelectDialog<Episode> {

	private final List<Episode> episodes;
	private final JCheckBox companions;

	// still null while the constructor of the superclass fills the list
	private Episode current;

	/**
	 * @param companions
	 *            option to choose the episode for other files as well, or null
	 */
	public EpisodeDialog(Component parent, String file, String description, List<Episode> episodes, JCheckBox companions) {
		super(parent, episodes, null, false, false, createHeader(file, companions));
		this.episodes = episodes;
		this.companions = companions;

		setTitle("Choose Episode");
		getMessageLabel().setText(description);
		getMessageLabel().putClientProperty(Translator.KEEP, Translator.ALL);
		getSearchField().putClientProperty("JTextField.placeholderText", "Filter by number or title");
		Accessibility.name(getSearchField(), "Filter by number or title");
		Accessibility.name(getList(), "Episodes");
		installAction(getRootPane(), JComponent.WHEN_IN_FOCUSED_WINDOW, getKeyStroke(VK_ESCAPE, 0), getCancelAction());

		setMinimumSize(WindowFit.scale(520, 420));
	}

	private static JComponent createHeader(String file, JCheckBox companions) {
		JPanel header = new JPanel(new MigLayout("insets 0 0 4 0, wrap, fillx", "[fill, grow]"));
		header.add(new JLabel(RenameListCellRenderer.plain(file)), "wmin 0");
		if (companions != null) {
			header.add(companions, "wmin 0");
		}
		return header;
	}

	public boolean isForCompanions() {
		return companions != null && companions.isSelected();
	}

	/**
	 * Start with the episode that the file has
	 */
	public void setCurrent(Episode episode) {
		current = episodes.get(indexOf(episodes, episode));
		setSelectedValue(current);
	}

	static int indexOf(List<Episode> episodes, Episode episode) {
		int index = episodes.indexOf(episode);
		for (int i = 0; index < 0 && i < episodes.size(); i++) {
			// e.g. a match that was stored by an earlier version
			Episode it = episodes.get(i);
			if (Objects.equals(it.getSeason(), episode.getSeason()) && Objects.equals(it.getEpisode(), episode.getEpisode()) && Objects.equals(it.getSpecial(), episode.getSpecial())) {
				index = i;
			}
		}
		return Math.max(index, 0);
	}

	@Override
	protected int getFilterSelection(List<Episode> matches) {
		if (current == null) {
			return 0;
		}
		if (getSearchField().getText().isBlank()) {
			return Math.max(0, matches.indexOf(current));
		}

		// 5 is more likely to be the episode of this season
		for (int i = 0; i < matches.size(); i++) {
			if (Objects.equals(matches.get(i).getSeason(), current.getSeason())) {
				return i;
			}
		}
		return 0;
	}

	@Override
	protected boolean matches(Episode episode, List<String> words) {
		return words.stream().allMatch(word -> matches(episode, word));
	}

	private static final Pattern SEASON_EPISODE = Pattern.compile("(?:s(\\d{1,4})e|(\\d{1,4})x)(\\d{0,8})");
	private static final Pattern SEASON = Pattern.compile("s(\\d{1,4})");
	private static final Pattern EPISODE = Pattern.compile("e(\\d{1,8})");

	/**
	 * @param word
	 *            number, e.g. 5, e5, 1x05, s01e05 or s1 for the whole season, or part of the title
	 */
	static boolean matches(Episode episode, String word) {
		Integer number = episode.getSpecial() != null ? episode.getSpecial() : episode.getEpisode();
		Integer season = episode.getSpecial() != null ? Integer.valueOf(0) : episode.getSeason();

		Matcher m = SEASON_EPISODE.matcher(word);
		if (m.matches()) {
			// 3x and 3x0 are not complete yet
			return isNumber(season, m.group(1) != null ? m.group(1) : m.group(2)) && (m.group(3).isEmpty() || m.group(3).equals("0") || isNumber(number, m.group(3)));
		}
		m = SEASON.matcher(word);
		if (m.matches()) {
			return isNumber(season, m.group(1));
		}
		m = EPISODE.matcher(word);
		if (m.matches()) {
			return isNumber(number, m.group(1));
		}

		String titles = normalize(Stream.of(episode.getTitle(), episode.getEnglishTitle()).filter(Objects::nonNull).collect(joining(" ")));
		if (word.matches("\\d{1,8}")) {
			return isNumber(number, word) || isNumber(episode.getAbsolute(), word) || episode.getAirdate() != null && isNumber(episode.getAirdate().getYear(), word) || List.of(titles.split("[^\\p{L}\\p{N}]+")).contains(word);
		}
		return titles.contains(word) || normalize(getLabel(episode)).contains(word) || episode.getSpecial() != null && "special".contains(word);
	}

	private static boolean isNumber(Integer value, String digits) {
		return value != null && value == Integer.parseInt(digits);
	}

	/**
	 * @return e.g. 1x05 · Out of Gas · 2002-10-25 · #5
	 */
	static String getLabel(Episode episode) {
		String number = null;
		if (episode.getSpecial() != null) {
			number = Messages.tr("Special") + " " + episode.getSpecial();
		} else if (episode.getEpisode() != null) {
			number = episode.getSeason() != null ? String.format("%dx%02d", episode.getSeason(), episode.getEpisode()) : String.format("%02d", episode.getEpisode());
		}
		String absolute = episode.getSeason() != null && episode.getAbsolute() != null ? "#" + episode.getAbsolute() : null;
		return Stream.of(number, episode.getTitle(), Objects.toString(episode.getAirdate(), null), absolute).filter(Objects::nonNull).collect(joining("  ·  "));
	}

	@Override
	protected String convertValueToString(Object value) {
		return RenameListCellRenderer.plain(getLabel((Episode) value));
	}

	@Override
	protected void configureValue(DefaultFancyListCellRenderer render, Object value) {
		super.configureValue(render, value);
		render.getAccessibleContext().setAccessibleName(getLabel((Episode) value));
	}

}
