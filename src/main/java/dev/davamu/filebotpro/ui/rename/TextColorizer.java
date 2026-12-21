package dev.davamu.filebotpro.ui.rename;

import static dev.davamu.filebotpro.util.FileUtilities.*;
import static dev.davamu.filebotpro.util.ui.SwingUI.*;

import java.awt.Color;
import java.io.File;
import java.text.Normalizer;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class TextColorizer {

	private Color pathRainbowBeginColor;
	private Color pathRainbowEndColor;

	private String before;
	private String after;

	public TextColorizer() {
		this("<html><nobr>", "</nobr></html>");
	}

	public TextColorizer(String before, String after) {
		this(before, after, new Color(0xCC3300), new Color(0x008080));
	}

	public TextColorizer(String before, String after, Color pathRainbowBeginColor, Color pathRainbowEndColor) {
		this.before = before;
		this.after = after;
		this.pathRainbowBeginColor = pathRainbowBeginColor;
		this.pathRainbowEndColor = pathRainbowEndColor;
	}

	public StringBuilder colorizePath(StringBuilder html, File file, boolean hasExtension) {
		return colorizePath(html, file, hasExtension, null);
	}

	/**
	 * @param known
	 *            words of the original file path (see {@link #words(String)}): words of the new name that are not among them are emphasized, or null to emphasize nothing
	 */
	public StringBuilder colorizePath(StringBuilder html, File file, boolean hasExtension, Set<String> known) {
		html.append(before);

		// colorize parent path
		List<File> path = listPath(file);
		for (int i = 0; i < path.size() - 1; i++) {
			float f = (path.size() <= 2) ? 1 : (float) i / (path.size() - 2);
			Color c = interpolateHSB(pathRainbowBeginColor, pathRainbowEndColor, f);
			html.append(String.format("<span style='color:rgb(%1$d, %2$d, %3$d)'>%4$s</span><span style='color:rgb(%1$d, %2$d, %3$d)'>/</span>", c.getRed(), c.getGreen(), c.getBlue(), escapeHTML(getFolderName(path.get(i)))));
		}

		// only colorize extension
		if (hasExtension) {
			appendName(html, getNameWithoutExtension(file.getName()), known);
			String extension = getExtension(file);
			if (extension != null) {
				html.append(String.format("<span style='color:#607080'>.%s</span>", escapeHTML(extension))); // highlight extension
			}
		} else {
			appendName(html, file.getName(), known);
		}

		return html.append(after);
	}

	private static final Pattern WORD = Pattern.compile("[\\p{L}\\p{N}'\u2019]+");
	private static final Pattern WORD_PART = Pattern.compile("\\p{N}+|[^\\p{N}]+");

	private void appendName(StringBuilder html, String name, Set<String> known) {
		if (known == null) {
			html.append(escapeHTML(name));
			return;
		}

		Matcher word = WORD.matcher(name);
		int position = 0;
		while (word.find()) {
			html.append(escapeHTML(name.substring(position, word.start())));
			if (isNewWord(word.group(), known)) {
				html.append("<b>").append(escapeHTML(word.group())).append("</b>");
			} else {
				html.append(escapeHTML(word.group()));
			}
			position = word.end();
		}
		html.append(escapeHTML(name.substring(position)));
	}

	/**
	 * Words of a file path in a form that can be compared: lower case, without accents and apostrophes, plus the numbers and words they are made of (e.g. s01e02 also gives 1 and 2)
	 */
	public static Set<String> words(String path) {
		Set<String> words = new HashSet<String>();
		Matcher word = WORD.matcher(path);
		while (word.find()) {
			String w = normalize(word.group());
			words.add(w);

			Matcher part = WORD_PART.matcher(w);
			while (part.find()) {
				words.add(normalizeNumber(part.group()));
			}
		}
		return words;
	}

	/**
	 * A word is new if the original path has neither the word itself nor all the numbers and words it is made of (e.g. S01E03 is new for 1x02, but S01E02 is not)
	 */
	static boolean isNewWord(String word, Set<String> known) {
		String w = normalize(word);
		if (w.isEmpty() || known.contains(w)) {
			return false;
		}

		Matcher part = WORD_PART.matcher(w);
		while (part.find()) {
			String p = normalizeNumber(part.group());

			// single letters between numbers say nothing (e.g. s, e and x in S01E02 and 1x02)
			if (p.length() > 1 || Character.isDigit(p.charAt(0)) || p.length() == w.length()) {
				if (!known.contains(p)) {
					return true;
				}
			}
		}
		return false;
	}

	private static String normalize(String word) {
		String w = Normalizer.normalize(word, Normalizer.Form.NFD).replaceAll("[\\p{M}'\u2019]", "");
		return w.toLowerCase();
	}

	private static String normalizeNumber(String part) {
		// 02 and 2 are the same number
		return Character.isDigit(part.charAt(0)) ? part.replaceFirst("^0+(?=.)", "") : part;
	}

}
