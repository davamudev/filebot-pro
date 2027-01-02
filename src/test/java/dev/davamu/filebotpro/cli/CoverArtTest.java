package dev.davamu.filebotpro.cli;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

import dev.davamu.filebotpro.WebServices;
import dev.davamu.filebotpro.web.Episode;
import dev.davamu.filebotpro.web.SearchResult;
import dev.davamu.filebotpro.web.SeriesInfo;
import dev.davamu.filebotpro.web.ThumbnailProvider;
import dev.davamu.filebotpro.web.ThumbnailProvider.ResolutionVariant;

public class CoverArtTest {

	private static Episode episode(int id) {
		SeriesInfo series = new SeriesInfo();
		series.setDatabase("AniDB");
		series.setId(id);
		series.setName("Cowboy Bebop");
		return new Episode("Cowboy Bebop", null, 1, "Asteroid Blues", 1, null, null, null, series);
	}

	@Test
	public void picturesOfAnime() throws Exception {
		// from the bundled index
		assertEquals(1, CoverArt.findRemote(episode(23)).size());
		assertEquals(CoverArt.findRemote(episode(23)).get(0).toURI(), ((ThumbnailProvider) WebServices.AniDB).getPoster(new SearchResult(23, "Cowboy Bebop"), ResolutionVariant.NORMAL));

		assertTrue(CoverArt.findRemote(episode(Integer.MAX_VALUE)).isEmpty());
		assertNull(((ThumbnailProvider) WebServices.AniDB).getPoster(new SearchResult(Integer.MAX_VALUE, "Unknown"), ResolutionVariant.NORMAL));
	}

}
