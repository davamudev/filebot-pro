package dev.davamu.filebotpro.web;

import java.util.List;
import java.util.Locale;

import dev.davamu.filebotpro.web.AbstractEpisodeListProvider.SeriesData;

/**
 * Episode lists for tests, so that nothing is looked up online
 */
public class EpisodeCache {

	public static void put(EpisodeListProvider provider, SeriesInfo series, List<Episode> episodes) throws Exception {
		SortOrder order = SortOrder.forName(series.getOrder());
		Locale language = Locale.forLanguageTag(series.getLanguage());
		((AbstractEpisodeListProvider) provider).getDataCache(order, language).put(series.getId(), new SeriesData(series, episodes));
	}

}
