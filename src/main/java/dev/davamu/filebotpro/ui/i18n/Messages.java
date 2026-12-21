package dev.davamu.filebotpro.ui.i18n;

import static java.nio.charset.StandardCharsets.*;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.text.Collator;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import dev.davamu.filebotpro.Language;
import dev.davamu.filebotpro.Settings;

/**
 * The texts of the interface in another language. The catalog of a language (messages_es.txt) lists each English text as it is written in the code, followed by
 * its translation; texts that are not listed stay in English. Texts with %s or %d stand for every text of that shape, e.g. "%d files".
 */
public final class Messages {

	public static final String LANGUAGE = "dev.davamu.filebotpro.language";

	// languages that have a catalog
	public static final List<String> LANGUAGES = List.of("en", "es");

	// before the catalog, which is read with them
	private static final Pattern PLACEHOLDER = Pattern.compile("%(?:\\d+\\$)?[sd]");
	private static final Pattern LETTER = Pattern.compile("\\p{L}{2}");
	private static final Pattern TEXT_NODE = Pattern.compile("(?<=>)[^<>]+(?=<)");
	private static final Pattern FRAME = Pattern.compile("(?s)(\\s*)(.*?)(\\s*(?::|…|\\.\\.\\.)?\\s*)");

	private static final Messages instance = load(getLanguage());

	public static Messages getInstance() {
		return instance;
	}

	/**
	 * Language of the interface: the -D option, or the choice in the preferences, or else the language of the system
	 */
	public static String getLanguage() {
		String language = System.getProperty(LANGUAGE);
		if (language == null || language.isBlank()) {
			language = getPreference();
		}
		if (language == null || language.isBlank()) {
			language = Locale.getDefault().getLanguage();
		}
		language = language.trim().toLowerCase(Locale.ROOT);
		return LANGUAGES.contains(language) ? language : "en";
	}

	/**
	 * @return en, es, or an empty text for the language of the system
	 */
	public static String getPreference() {
		try {
			String value = Settings.forPackage(Messages.class).get("language", "");
			return value == null ? "" : value;
		} catch (Exception e) {
			return "";
		}
	}

	public static void setPreference(String language) {
		if (language == null || language.isBlank()) {
			Settings.forPackage(Messages.class).remove("language");
		} else {
			Settings.forPackage(Messages.class).put("language", language);
		}
	}

	/**
	 * @return the text in the language of the interface, or the text itself
	 */
	public static String tr(String text) {
		return instance.translate(text);
	}

	/**
	 * A text that means different things in different places, e.g. Network (of computers, or a TV network): listed in the catalog as Context|Text
	 */
	public static String tr(String context, String text) {
		String known = instance.exact.get(context + "|" + text);
		return known != null ? known : instance.translate(text);
	}

	/**
	 * Name of a language in the language of the interface (e.g. Alemán for German), or its English name if there is none
	 */
	public static String languageName(Language language) {
		return instance.nameOf(language);
	}

	/**
	 * Languages in the alphabetical order of their names in the language of the interface
	 */
	public static List<Language> sortLanguages(List<Language> languages) {
		if (instance.isEmpty()) {
			return languages;
		}
		Collator collator = Collator.getInstance(Locale.forLanguageTag(instance.language));
		List<Language> sorted = new ArrayList<Language>(languages);
		sorted.sort(Comparator.comparing(Messages::languageName, collator));
		return sorted;
	}

	String nameOf(Language language) {
		if (language == null) {
			return null;
		}

		String english = language.getName();
		if (isEmpty()) {
			return english;
		}

		// names of the JDK for plain languages (e.g. alemán); the catalog for regional ones (e.g. Brazilian Portuguese) and for All Languages
		Locale display = Locale.forLanguageTag(this.language);
		String code = language.getCode();
		String name = Locale.of(code).getDisplayLanguage(display);
		if (name.isBlank() || name.equalsIgnoreCase(code) || !code.equals(language.getLocale().getLanguage())) {
			return translate(english);
		}
		return name.substring(0, 1).toUpperCase(display) + name.substring(1);
	}

	static Messages load(String language) {
		if (language == null || language.equals("en")) {
			return new Messages("en", Collections.emptyMap());
		}

		try (InputStream in = Messages.class.getResourceAsStream("messages_" + language + ".txt")) {
			if (in == null) {
				return new Messages("en", Collections.emptyMap());
			}
			return new Messages(language, read(new InputStreamReader(in, UTF_8)));
		} catch (IOException e) {
			return new Messages("en", Collections.emptyMap());
		}
	}

	/**
	 * Pairs of lines (English, translation) separated by blank lines; lines that start with # are comments, and \n is a line break
	 */
	static Map<String, String> read(Reader reader) throws IOException {
		Map<String, String> catalog = new LinkedHashMap<String, String>();
		BufferedReader lines = new BufferedReader(reader);

		String key = null;
		for (String line = lines.readLine(); line != null; line = lines.readLine()) {
			if (line.startsWith("\uFEFF")) {
				line = line.substring(1);
			}
			if (line.startsWith("#")) {
				continue;
			}
			if (line.isBlank()) {
				key = null;
			} else if (key == null) {
				key = unescape(line);
			} else {
				catalog.putIfAbsent(key, unescape(line));
				key = null;
			}
		}
		return catalog;
	}

	private static String unescape(String line) {
		return line.replace("\\n", "\n");
	}

	private final String language;
	private final Map<String, String> exact = new HashMap<String, String>();
	private final List<Rule> rules = new ArrayList<Rule>();

	// texts change often (e.g. counts), so remember what has been looked up
	private final Map<String, String> cache = Collections.synchronizedMap(new LinkedHashMap<String, String>(256, 0.75f, true) {

		@Override
		protected boolean removeEldestEntry(Map.Entry<String, String> eldest) {
			return size() > 2000;
		}
	});

	Messages(String language, Map<String, String> catalog) {
		this.language = language;

		catalog.forEach((key, value) -> {
			if (PLACEHOLDER.matcher(key).find()) {
				rules.add(new Rule(key, value));
			} else {
				exact.put(key, value);
			}
		});
	}

	public String getCatalogLanguage() {
		return language;
	}

	public boolean isEmpty() {
		return exact.isEmpty() && rules.isEmpty();
	}

	public String translate(String text) {
		if (text == null || text.isEmpty() || isEmpty()) {
			return text;
		}

		String known = exact.get(text);
		if (known != null) {
			return known;
		}

		// texts without letters, and long texts (e.g. the contents of a document), are nobody's message
		if (text.length() > 600 || !LETTER.matcher(text).find()) {
			return text;
		}

		String cached = cache.get(text);
		if (cached != null) {
			return cached;
		}

		String result = text;

		// the same text with other space around it, or with a colon or dots at the end
		Matcher frame = FRAME.matcher(text);
		if (frame.matches() && !frame.group(2).equals(text) && exact.containsKey(frame.group(2))) {
			result = frame.group(1) + exact.get(frame.group(2)) + frame.group(3);
		} else if (text.indexOf('<') >= 0 && text.indexOf('>') > 0) {
			// formatted text: the texts between the tags
			Matcher node = TEXT_NODE.matcher(text);
			StringBuilder sb = new StringBuilder();
			while (node.find()) {
				node.appendReplacement(sb, Matcher.quoteReplacement(translate(node.group())));
			}
			node.appendTail(sb);
			result = sb.toString();
		} else {
			for (Rule rule : rules) {
				String translation = rule.apply(text);
				if (translation != null) {
					result = translation;
					break;
				}
			}
		}

		cache.put(text, result);
		return result;
	}

	/**
	 * A text with placeholders, e.g. "%d of %d files" for "%d de %d archivos"
	 */
	private class Rule {

		private final Pattern pattern;
		private final String translation;
		private final int groups;

		Rule(String key, String translation) {
			StringBuilder regex = new StringBuilder("(?s)");
			Matcher m = PLACEHOLDER.matcher(key);
			int position = 0;
			int count = 0;
			while (m.find()) {
				regex.append(Pattern.quote(key.substring(position, m.start())));
				regex.append(m.group().endsWith("d") ? "([+-]?[\\d.,]+)" : "(.*?)");
				position = m.end();
				count++;
			}
			regex.append(Pattern.quote(key.substring(position)));

			this.pattern = Pattern.compile(regex.toString());
			this.translation = translation;
			this.groups = count;
		}

		String apply(String text) {
			Matcher m = pattern.matcher(text);
			if (!m.matches()) {
				return null;
			}

			// the values in their order, or by number (%2$s) if the translation says them in another order
			StringBuilder result = new StringBuilder();
			Matcher p = PLACEHOLDER.matcher(translation);
			int position = 0;
			int next = 1;
			while (p.find()) {
				result.append(translation, position, p.start());
				String placeholder = p.group();
				int index = placeholder.contains("$") ? Integer.parseInt(placeholder.substring(1, placeholder.indexOf('$'))) : next++;
				if (index >= 1 && index <= groups) {
					// a value may be a message itself, e.g. the name of an action
					String value = m.group(index);
					result.append(exact.getOrDefault(value, value));
				}
				position = p.end();
			}
			result.append(translation.substring(position));
			return result.toString();
		}
	}

}
