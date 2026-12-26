package dev.davamu.filebotpro.format;

import static java.util.Map.*;

import java.lang.reflect.Method;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.time.Duration;
import java.time.temporal.Temporal;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import dev.davamu.filebotpro.Language;
import dev.davamu.filebotpro.web.SimpleDate;

/**
 * Formats that only put values together, e.g. {plex.id} or {n} - {s00e00} - {absolute.pad(3)}. Any other expression is Groovy code, which can do whatever the application
 * can do (read files, run programs), so it must not be taken from others.
 *
 * Only what is listed here is plain: values, parts of them, and functions that change how a value is written. Groovy finds a way from almost any other object to its class,
 * its files or its class loader, so what is not known to be harmless is refused.
 */
public final class PlainExpression {

	// {plex.id}, {jellyfin.year.id}
	private static final Set<String> NAMING = Set.of("plex", "kodi", "emby", "jellyfin");
	private static final Set<String> NAMING_PARTS = Set.of("id", "year", "name", "tail");

	// {order.DVD.sxe}, {localize.spa.n}: the values of another episode or movie
	private static final Set<String> SELECTORS = Set.of("order", "localize", "db", "AnimeList", "XEM");

	// {info.status}, {info.certifications.DE}, {video.codecID}: named values of a record
	private static final Set<String> RECORDS = Set.of("info", "omdb", "media", "menu", "image", "video", "audio", "text", "chapters", "exif", "camera", "location", "mediaTags");
	private static final Set<String> NO_RECORD_PARTS = Set.of("class", "metaclass", "declaringclass", "properties", "metapropertyvalues", "text", "bytes", "content", "classloader", "module", "protectiondomain");

	// {series.name}, {disc.title}
	private static final Map<String, Set<String>> OBJECTS = ofEntries( //
			entry("series", Set.of("name", "id", "database", "order", "language", "originalLanguage", "type", "network", "status", "rating", "ratingCount", "runtime", "certification", "genres", "aliasNames", "startDate", "countries")), //
			entry("disc", Set.of("type", "title", "extra", "folder", "disc", "index", "release")));

	// {f.name}: names, never the contents or other files
	private static final Set<String> FILES = Set.of("f", "file", "folder", "history", "mediaPath", "relativeFile");
	private static final Set<String> FILE_PARTS = Set.of("name", "nameWithoutExtension", "extension", "parent", "path", "structurePathTail");

	// {bytes.GB}, {vbr.Mbps}, {d.year}, {lang.ISO3}
	private static final Set<String> VALUE_PARTS = Set.of("ISO2", "ISO3", "ISO3B", "KB", "MB", "GB", "TB", "KiB", "MiB", "GiB", "TiB", "kbps", "Mbps", "year", "month", "monthValue", "day", "dayOfMonth", "hour", "minute", "second");

	private static final Set<String> VALUES = getValueBindings();

	private static final String NUMBER = "[0-9]{1,3}";
	private static final String TEXT = "(?:'[^'\"\\\\$\\r\\n]{0,40}'|\"[^'\"\\\\$\\r\\n]{0,40}\")";
	private static final String OPTIONAL_TEXT = "(?:" + TEXT + ")?";
	// a date pattern, but not a width as in %999999999s
	private static final String PATTERN = "(?:'[^'\"\\\\$%\\r\\n]{0,40}'|\"[^'\"\\\\$%\\r\\n]{0,40}\")?";

	// functions with the arguments they take: no regular expressions, which can take forever
	private static final Map<String, Pattern> FUNCTIONS = ofEntries( //
			arguments("pad", NUMBER), arguments("truncate", NUMBER), arguments("take", NUMBER), arguments("drop", NUMBER), arguments("round", "[0-9]?"), //
			arguments("upper", ""), arguments("lower", ""), arguments("toUpperCase", ""), arguments("toLowerCase", ""), arguments("trim", ""), arguments("upperInitial", ""), arguments("lowerTrail", ""), //
			arguments("sortName", ""), arguments("sortInitial", ""), arguments("initialName", ""), arguments("acronym", ""), arguments("roman", ""), arguments("asciiQuotes", ""), arguments("first", ""), arguments("last", ""), arguments("size", ""), //
			arguments("ascii", OPTIONAL_TEXT), arguments("replacePart", OPTIONAL_TEXT), arguments("replaceTrailingBrackets", OPTIONAL_TEXT), arguments("format", PATTERN), //
			arguments("space", TEXT), arguments("slash", TEXT), arguments("join", TEXT), arguments("joining", TEXT), arguments("colon", TEXT + "(?: *, *" + TEXT + ")?"));

	// each one can make a text longer
	private static final int MAX_FUNCTIONS = 4;
	private static final int MAX_LENGTH = 2000;

	// possessive quantifiers, so that no text takes long to check
	private static final String NAME = "[A-Za-z_][A-Za-z0-9_]*+";
	private static final Pattern BINDING = Pattern.compile(" *+(" + NAME + ")");
	private static final Pattern PART = Pattern.compile("\\.(" + NAME + ")(?!\\()");
	private static final Pattern FUNCTION = Pattern.compile("\\.(" + NAME + ")\\(([^()]*+)\\)");

	private static Map.Entry<String, Pattern> arguments(String function, String pattern) {
		return entry(function, Pattern.compile(pattern));
	}

	/**
	 * Bindings that are texts, numbers and dates, exactly as they are defined: {runtime} is a binding, but {Runtime} is a class
	 */
	private static Set<String> getValueBindings() {
		Set<String> names = new HashSet<String>(Set.of("id"));
		for (Method method : MediaBindingBean.class.getMethods()) {
			Define define = method.getAnnotation(Define.class);
			if (define != null && isValue(method.getGenericReturnType())) {
				names.addAll(Set.of(define.value()));
			}
		}
		names.remove(Define.undefined);
		// a value that the server was started with
		names.remove("label");
		return Set.copyOf(names);
	}

	private static boolean isValue(Type type) {
		if (type instanceof ParameterizedType) {
			ParameterizedType list = (ParameterizedType) type;
			return list.getRawType() == List.class && isValue(list.getActualTypeArguments()[0]);
		}
		if (type instanceof Class) {
			Class<?> c = (Class<?>) type;
			return c.isPrimitive() || c == String.class || c == Boolean.class || c == Language.class || c == SimpleDate.class || c == Duration.class || Number.class.isAssignableFrom(c) || Temporal.class.isAssignableFrom(c);
		}
		return false;
	}

	/**
	 * @param format
	 *            text with expressions in curly brackets, e.g. Movies/{n} ({y})
	 */
	public static boolean isPlainFormat(String format) {
		if (format.length() > MAX_LENGTH) {
			return false;
		}
		int position = 0;
		while (true) {
			int open = format.indexOf('{', position);
			int close = format.indexOf('}', position);
			if (open < 0) {
				return close < 0;
			}
			// the first bracket that follows must close this one, so there are no closures
			if (close < open || !isPlainExpression(format.substring(open + 1, close))) {
				return false;
			}
			position = close + 1;
		}
	}

	/**
	 * @param expression
	 *            expression without curly brackets, e.g. db.AniDB.n
	 */
	public static boolean isPlainExpression(String expression) {
		Matcher m = BINDING.matcher(expression);
		if (expression.length() > MAX_LENGTH || !m.lookingAt()) {
			return false;
		}
		String binding = m.group(1);
		String rest = expression.substring(m.end());

		// parts first, so that nothing can be reached from the result of a function
		List<String> parts = new ArrayList<String>();
		for (m = PART.matcher(rest); m.lookingAt(); m = PART.matcher(rest)) {
			parts.add(m.group(1));
			rest = rest.substring(m.end());
		}
		if (!isPlainValue(binding, parts)) {
			return false;
		}

		int functions = 0;
		for (m = FUNCTION.matcher(rest); m.lookingAt(); m = FUNCTION.matcher(rest)) {
			Pattern arguments = FUNCTIONS.get(m.group(1));
			if (arguments == null || !arguments.matcher(m.group(2).trim()).matches() || ++functions > MAX_FUNCTIONS) {
				return false;
			}
			rest = rest.substring(m.end());
		}

		// nothing else, not even a line break
		return rest.chars().allMatch(c -> c == ' ');
	}

	private static boolean isPlainValue(String binding, List<String> parts) {
		if (VALUES.contains(binding)) {
			return parts.isEmpty() || parts.size() == 1 && VALUE_PARTS.contains(parts.get(0));
		}
		if (NAMING.contains(binding)) {
			return NAMING_PARTS.containsAll(parts);
		}
		if (FILES.contains(binding)) {
			return parts.isEmpty() || parts.size() == 1 && FILE_PARTS.contains(parts.get(0));
		}
		if (RECORDS.contains(binding)) {
			return (parts.size() == 1 || parts.size() == 2) && parts.stream().map(String::toLowerCase).noneMatch(NO_RECORD_PARTS::contains);
		}
		if (OBJECTS.containsKey(binding)) {
			return parts.size() == 1 && OBJECTS.get(binding).contains(parts.get(0));
		}
		// a database of a mapper (e.g. db.AniDB), or a value of what has been selected
		if (SELECTORS.contains(binding)) {
			return parts.size() == 1 || parts.size() > 1 && isPlainValue(parts.get(1), parts.subList(2, parts.size()));
		}
		return binding.equals("seasonize") && (parts.isEmpty() || isPlainValue(parts.get(0), parts.subList(1, parts.size())));
	}

	private PlainExpression() {
		throw new UnsupportedOperationException();
	}

}
