package dev.davamu.filebotpro.ui.rename;

import static dev.davamu.filebotpro.util.FileUtilities.*;

import java.io.File;
import java.util.Map;

import dev.davamu.filebotpro.similarity.Match;

/**
 * The name that the user has typed for a file, which keeps its match
 */
class EditedNameFormatter implements MatchFormatter {

	private final String name;

	/**
	 * @param name
	 *            new name without extension
	 */
	public EditedNameFormatter(String name) {
		this.name = name;
	}

	@Override
	public boolean canFormat(Match<?, ?> match) {
		return true;
	}

	@Override
	public String preview(Match<?, ?> match) {
		return name;
	}

	@Override
	public String format(Match<?, ?> match, boolean extension, Map<?, ?> context) {
		String type = extension && match.getCandidate() instanceof File ? getExtension((File) match.getCandidate()) : null;
		return type == null ? name : name + '.' + type;
	}

}
