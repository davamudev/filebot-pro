
package dev.davamu.filebotpro.ui.rename;

import java.io.File;
import java.util.Map;

import dev.davamu.filebotpro.similarity.Match;

public interface MatchFormatter {

	public boolean canFormat(Match<?, ?> match);

	public String preview(Match<?, ?> match);

	public String format(Match<?, ?> match, boolean extension, Map<?, ?> context) throws Exception;

	/**
	 * @param outputFolder
	 *            folder for new names that are not a full path, or null if files stay in their media folder
	 */
	default String format(Match<?, ?> match, boolean extension, Map<?, ?> context, File outputFolder) throws Exception {
		return format(match, extension, context);
	}

}
