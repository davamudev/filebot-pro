package dev.davamu.filebotpro.media;

import static java.util.stream.Collectors.*;

import java.util.Objects;
import java.util.stream.Stream;

/**
 * What tells a file apart from the other files of the same movie, so that they do not get the same name
 *
 * @param edition
 *            e.g. Extended, or null
 * @param resolution
 *            e.g. 2160p, or null if there is no other file that has only another resolution
 * @param several
 *            true if there are other versions of the movie
 * @param fileName
 *            current name of the file without extension, or null
 */
public record MovieVersion(String edition, String resolution, boolean several, String fileName) {

	public static final MovieVersion NONE = new MovieVersion(null, null, false, null);

	/** start option: "versions" to write the edition only if there are several versions of a movie */
	public static final String EDITIONS = "dev.davamu.filebotpro.naming.editions";

	/**
	 * A file that has the name of the movie already keeps it when another version is added
	 *
	 * @param name
	 *            new name of the file without the resolution
	 */
	public MovieVersion withoutResolutionIfNamed(String name) {
		return name.equals(fileName) ? withoutResolution() : this;
	}

	public MovieVersion withoutResolution() {
		return new MovieVersion(edition, null, several, fileName);
	}

	/**
	 * @return e.g. Extended 2160p, or an empty text if there is nothing to tell
	 */
	public String getLabel() {
		return Stream.of(edition, resolution).filter(Objects::nonNull).collect(joining(" "));
	}

	/**
	 * @return e.g. Avatar (2009) - Extended for Avatar (2009)
	 */
	public String appendTo(String name) {
		return append(name, withoutResolutionIfNamed(append(name, withoutResolution().getLabel())).getLabel());
	}

	private static String append(String name, String label) {
		return label.isEmpty() ? name : name + " - " + label;
	}

}
