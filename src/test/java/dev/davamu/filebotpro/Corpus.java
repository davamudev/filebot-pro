package dev.davamu.filebotpro;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.params.provider.Arguments;

/**
 * Test cases kept in tab separated files (corpus/*.tsv), so that a new case is one new line. Empty lines and lines that start with # are ignored.
 */
public final class Corpus {

	public static final String NONE = "-";
	public static final String ANY = "*";

	private Corpus() {
		throw new UnsupportedOperationException();
	}

	public static Stream<Arguments> read(String name, int columns) {
		List<Arguments> rows = new ArrayList<Arguments>();

		try (InputStream in = Corpus.class.getResourceAsStream("corpus/" + name)) {
			if (in == null) {
				throw new IllegalArgumentException("Corpus not found: " + name);
			}

			BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
			for (String line = reader.readLine(); line != null; line = reader.readLine()) {
				if (line.isBlank() || line.startsWith("#")) {
					continue;
				}

				String[] row = line.split("\t", -1);
				if (row.length != columns) {
					throw new IllegalArgumentException(String.format("%s: %d columns expected: %s", name, columns, Arrays.toString(row)));
				}
				rows.add(Arguments.of((Object[]) row));
			}
		} catch (IOException e) {
			throw new UncheckedIOException(e);
		}

		return rows.stream();
	}

	/**
	 * Values of a corpus column that holds a list separated by spaces, or an empty list for "-"
	 */
	public static List<String> list(String column) {
		return NONE.equals(column) ? List.of() : List.of(column.split(" "));
	}

	public static String value(String column) {
		return NONE.equals(column) ? null : column;
	}

}
