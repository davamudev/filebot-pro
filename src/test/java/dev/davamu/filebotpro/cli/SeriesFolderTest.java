package dev.davamu.filebotpro.cli;

import static org.junit.jupiter.api.Assertions.*;

import java.io.File;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import dev.davamu.filebotpro.web.Episode;

/**
 * Where the artwork and the NFO file of a series go
 */
public class SeriesFolderTest {

	private static final File MEDIA = new File("/volume1/media").getAbsoluteFile();

	private static File getSeriesFolder(String series, String path) throws Exception {
		return MetadataMethods.getSeriesFolder(new Episode(series, 1, 1, "Pilot"), new File(MEDIA, path));
	}

	@ParameterizedTest
	@CsvSource(delimiter = '|', value = { //
			"Firefly | TV/Firefly/Season 01/Firefly - S01E01.mkv | TV/Firefly", //
			"Firefly | TV/Firefly/Season 1 - The Beginning/01.mkv | TV/Firefly", //
			"Firefly | TV/Firefly (2002) {tvdb-78874}/Season 01/Firefly - S01E01.mkv | TV/Firefly (2002) {tvdb-78874}", //
			"Firefly | TV/Firefly/Specials/Firefly - S00E01.mkv | TV/Firefly", //
			"Firefly | TV/Firefly/S01/Firefly - S01E01.mkv | TV/Firefly", //
			"Firefly | TV/Firefly/01/Firefly - S01E01.mkv | TV/Firefly", //
			"Firefly | TV/Firefly/Firefly S01/Firefly - S01E01.mkv | TV/Firefly", //
			"MythBusters | TV/MythBusters/Season 2003/MythBusters - S2003E01.mkv | TV/MythBusters", //
			"Game of Thrones | TV/Juego de tronos/Temporada 1/Juego de tronos - 1x01.mkv | TV/Juego de tronos", //
			"Game of Thrones | TV/Juego de tronos/1ª temporada/Juego de tronos - 1x01.mkv | TV/Juego de tronos", //
			"Dark | Serien/Dark/Staffel 1/Dark - S01E01.mkv | Serien/Dark", //
			"三体 | 剧集/三体/第1季/三体 - S01E01.mkv | 剧集/三体", //
			// no season folders
			"Chernobyl | TV/Chernobyl/Chernobyl - S01E01.mkv | TV/Chernobyl", //
			"Chernobyl | TV/Chernobyl (2019)/Chernobyl - S01E01.mkv | TV/Chernobyl (2019)", //
			"Game of Thrones | TV/Juego de tronos/Juego de tronos - 1x01.mkv | TV/Juego de tronos", //
			"24 | TV/24/24 - S01E01.mkv | TV/24", //
			"24 | TV/24/Season 01/24 - S01E01.mkv | TV/24", //
			"Firefly | Downloads/Firefly Season 1/Firefly - S01E01.mkv | Downloads/Firefly Season 1", //
			// folders with another name than the series in the database
			"Suits | Mis Series/La clave del exito/Suits - S01E01.mkv | Mis Series/La clave del exito", //
			"Game of Thrones | Series/Juego de tronos/Game of Thrones - S01E01.mkv | Series/Juego de tronos", //
			"Attack on Titan | Anime/Shingeki no Kyojin/Attack on Titan - S01E01.mkv | Anime/Shingeki no Kyojin", //
			"Money Heist | Mis Series/La casa de papel/La casa de papel S01/x.mkv | Mis Series/La casa de papel", //
			"Money Heist | Mis Series/La casa de papel (2017)/La casa de papel - Temporada 1/x.mkv | Mis Series/La casa de papel (2017)", //
			"Money Heist | Mis Series/La casa de papel/Parte 1/x.mkv | Mis Series/La casa de papel", //
			"Money Heist | Mis Series/La casa de papel/Season One/x.mkv | Mis Series/La casa de papel", //
			// a number as name
			"86 EIGHTY-SIX | Mis animes/86/86 - 01.mkv | Mis animes/86", //
			"86 EIGHTY-SIX | TV/86/86 - 01.mkv | TV/86", //
			"86 EIGHTY-SIX | TV/86/Season 01/86 - 01.mkv | TV/86", //
			"9-1-1 | TV Shows/9-1-1/9/x.mkv | TV Shows/9-1-1", //
			"3% | TV Shows/3%/3/x.mkv | TV Shows/3%", //
			"1883 | TV/1883/1883 - S01E01.mkv | TV/1883", //
			"Alias | TV/A/Alias/Season 1/Alias - 1x01.mkv | TV/A/Alias", //
			// franchises
			"Star Trek: Voyager | TV Shows/Star Trek/Voyager/x.mkv | TV Shows/Star Trek/Voyager", //
			"The Office (US) | TV Shows/The Office/US/x.mkv | TV Shows/The Office/US", //
			"Dragon Ball Z | Anime/Dragon Ball/Z/x.mkv | Anime/Dragon Ball/Z", //
			"The Mandalorian | TV Shows/Star Wars/The Mandalorian/Season 1/x.mkv | TV Shows/Star Wars/The Mandalorian", //
	})
	public void folderOfTheSeries(String series, String path, String folder) throws Exception {
		assertEquals(new File(MEDIA, folder), getSeriesFolder(series, path));
	}

	/**
	 * Names of seasons in a folder that is not called like the series in the database
	 */
	@ParameterizedTest
	@ValueSource(strings = { "Season 1", "Season One", "2nd Season", "Second Season", "The Final Season", "Series 2", "S01", "S01 (2017)", "S01 [1080p]", "S01 - Parte uno", "S01.1080p.WEB-DL-GROUP", "01", "2017", //
			"Temporada 1", "1ª temporada", "1.ª Temporada", "2a Temporada", "Primera temporada", "Parte 1", "Libro 1", "Saison 1", "1ère saison", "2ème saison", "Staffel 1", "1. Staffel", "Stagione 1", "Сезон 1", //
			"第1季", "第一季", "第2期", "シーズン1", "시즌 1", "Cour 2", "Book 1", "Volume 1", "Specials", "Especiales", "Spéciaux", "Especiais", "Speciali", "OVA", "OVAs", "Extras", "Featurettes", "Behind The Scenes", //
			"La casa de papel S01", "La casa de papel - Temporada 1", "La Casa de Papel (2017) S01" })
	public void seasonFolders(String season) throws Exception {
		assertEquals(new File(MEDIA, "Series/La casa de papel"), getSeriesFolder("Money Heist", "Series/La casa de papel/" + season + "/1.mkv"));
	}

	@Test
	public void libraryAndDownloadFoldersBelongToNoSeries() throws Exception {
		assertNull(getSeriesFolder("Firefly", "Downloads/Firefly - S01E01.mkv"));
		assertNull(getSeriesFolder("Firefly", "TV Shows/Firefly - S01E01.mkv"));
		assertNull(getSeriesFolder("Firefly", "TV Shows/Season 01/Firefly - S01E01.mkv"));

		// a series that is called like a library folder
		assertEquals(new File(MEDIA, "TV Shows/Kids"), getSeriesFolder("Kids", "TV Shows/Kids/Kids - S01E01.mkv"));
	}

}
