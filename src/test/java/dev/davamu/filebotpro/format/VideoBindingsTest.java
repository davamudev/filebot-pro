package dev.davamu.filebotpro.format;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import dev.davamu.filebotpro.mediainfo.CachedMediaInfo;
import dev.davamu.filebotpro.mediainfo.MediaInfo;
import dev.davamu.filebotpro.mediainfo.MediaInfo.StreamKind;

/**
 * Bindings that are read from the properties of a video
 */
public class VideoBindingsTest {

	private static MediaBindingBean video(Map<String, String> properties) {
		return new MediaBindingBean(null, null) {

			@Override
			public synchronized MediaInfo getMediaInfo() {
				return new CachedMediaInfo(Map.of(StreamKind.Video, List.of(properties)));
			}
		};
	}

	@ParameterizedTest
	@CsvSource(delimiter = '|', nullValues = "-", value = { //
			// format | profile | compatibility | text | {doviProfile}
			"Dolby Vision | dvhe.05 | '' | Dolby Vision, Version 1.0, dvhe.05.06, BL+RPU | 5", //
			"Dolby Vision / SMPTE ST 2086 | dvhe.08 / '' | HDR10 / HDR10 | Dolby Vision, Version 1.0, dvhe.08.06, BL+RPU, HDR10 compatible / SMPTE ST 2086, HDR10 compatible | 8.1", //
			"Dolby Vision | dvhe.08 | HLG | Dolby Vision, Version 1.0, dvhe.08.06, BL+RPU, HLG compatible | 8.4", //
			"Dolby Vision | dvhe.08 | '' | Dolby Vision, Version 1.0, dvhe.08.06, BL+RPU | 8", //
			"SMPTE ST 2086 / Dolby Vision | dvhe.07 | HDR10 / Blu-ray | Dolby Vision, Version 1.0, dvhe.07.06, BL+EL+RPU, Blu-ray compatible | 7", //
			"Dolby Vision / SMPTE ST 2086 | dvhe.07 | Blu-ray / HDR10 | Dolby Vision, Version 1.0, Profile 7.6, dvhe.07.06, BL+EL+RPU, no metadata compression, Blu-ray compatible / SMPTE ST 2086, HDR10 compatible | 7", //
			"Dolby Vision | dvhe.05 | '' | Dolby Vision, Version 1.0, Profile 5.0, dvhe.05.06, BL+RPU | 5", //
			"Dolby Vision | dvhe.08 | HDR10 | Dolby Vision, Version 1.0, Profile 8.1, dvhe.08.06, BL+RPU, HDR10 compatible | 8.1", //
			"Dolby Vision | dav1.10 | HDR10 | Dolby Vision, Version 1.0, Profile 10.1, dav1.10.06, BL+RPU | 10.1", //
			"Dolby Vision | '' | '' | '' | -", //
			"SMPTE ST 2086 | '' | HDR10 | SMPTE ST 2086, HDR10 compatible | -" //
	})
	public void dolbyVision(String format, String profile, String compatibility, String text, String expected) {
		MediaBindingBean video = video(Map.of("HDR_Format", format, "HDR_Format_Profile", profile, "HDR_Format_Compatibility", compatibility, "HDR_Format/String", text));
		assertEquals(expected, video.getDolbyVisionProfile());
	}

}
