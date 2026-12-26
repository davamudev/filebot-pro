
package dev.davamu.filebotpro.ui.rename;

import static dev.davamu.filebotpro.util.FileUtilities.*;

import java.io.File;
import java.util.Map;

import dev.davamu.filebotpro.format.MediaBindingBean;
import dev.davamu.filebotpro.media.MovieVersion;
import dev.davamu.filebotpro.similarity.Match;
import dev.davamu.filebotpro.web.Movie;
import dev.davamu.filebotpro.web.MoviePart;

class MovieFormatter implements MatchFormatter {

	@Override
	public boolean canFormat(Match<?, ?> match) {
		return match.getValue() instanceof Movie;
	}

	@Override
	public String preview(Match<?, ?> match) {
		return format(match, MovieVersion.NONE);
	}

	private String format(Match<?, ?> match, MovieVersion version) {
		Movie movie = (Movie) match.getValue();
		StringBuilder name = new StringBuilder();

		// format as single-file or multi-part movie
		name.append(version.appendTo(movie.getName() + " (" + movie.getYear() + ")"));

		if (movie instanceof MoviePart) {
			MoviePart part = (MoviePart) movie;
			if (part.getPartCount() > 1) {
				name.append(".CD").append(part.getPartIndex());
			}
		}

		// remove path separators if the name contains any / or \
		return replacePathSeparators(name);
	}

	@Override
	public String format(Match<?, ?> match, boolean extension, Map<?, ?> context) {
		// tell the theatrical and the extended version apart
		return format(match, match.getCandidate() instanceof File ? new MediaBindingBean(match.getValue(), (File) match.getCandidate(), (Map<File, ?>) context).getMovieVersion(false) : MovieVersion.NONE);
	}

}
