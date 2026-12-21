package dev.davamu.filebotpro.media;

import static org.junit.jupiter.api.Assertions.*;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;

import javax.imageio.ImageIO;

import org.jaudiotagger.audio.AudioFileIO;
import org.jaudiotagger.tag.FieldKey;
import org.jaudiotagger.tag.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import dev.davamu.filebotpro.web.AudioTrack;
import dev.davamu.filebotpro.web.SimpleDate;

/**
 * Tags are written into audio files and can be read again
 */
public class AudioTagsTest {

	@TempDir
	Path folder;

	private File mp3(String name) throws Exception {
		// silent MPEG-1 Layer III frames (128 kbit/s, 44.1 kHz)
		ByteArrayOutputStream bytes = new ByteArrayOutputStream();
		for (int i = 0; i < 80; i++) {
			bytes.write(new byte[] { (byte) 0xFF, (byte) 0xFB, (byte) 0x90, 0x00 });
			bytes.write(new byte[413]);
		}
		return Files.write(folder.resolve(name), bytes.toByteArray()).toFile();
	}

	private File wav(String name) throws Exception {
		int samples = 8000;
		ByteBuffer wav = ByteBuffer.allocate(44 + samples * 2).order(ByteOrder.LITTLE_ENDIAN);
		wav.put("RIFF".getBytes()).putInt(36 + samples * 2).put("WAVE".getBytes());
		wav.put("fmt ".getBytes()).putInt(16).putShort((short) 1).putShort((short) 1).putInt(8000).putInt(16000).putShort((short) 2).putShort((short) 16);
		wav.put("data".getBytes()).putInt(samples * 2);
		return Files.write(folder.resolve(name), wav.array()).toFile();
	}

	private static final AudioTrack TRACK = new AudioTrack("Radiohead", "Karma Police", "OK Computer", "Radiohead", "Karma Police", "Alternative Rock", new SimpleDate(1997, 6, 16), 1, 2, 6, 12, "recording-id", "MusicBrainz");

	@Test
	public void supportedFiles() {
		assertTrue(AudioTags.isSupported(new File("a.MP3")));
		assertTrue(AudioTags.isSupported(new File("a.flac")));
		assertTrue(AudioTags.isSupported(new File("a.m4a")));
		assertFalse(AudioTags.isSupported(new File("a.mkv")));
		assertFalse(AudioTags.isSupported(new File("a.opus")));
	}

	@Test
	public void tagsOfAnMp3File() throws Exception {
		File file = mp3("song.mp3");
		long size = file.length();

		File cover = folder.resolve("cover.png").toFile();
		ImageIO.write(new BufferedImage(8, 8, BufferedImage.TYPE_INT_RGB), "png", cover);

		AudioTags.write(file, TRACK, cover);

		Tag tag = AudioFileIO.read(file).getTag();
		assertEquals("Radiohead", tag.getFirst(FieldKey.ARTIST));
		assertEquals("Karma Police", tag.getFirst(FieldKey.TITLE));
		assertEquals("OK Computer", tag.getFirst(FieldKey.ALBUM));
		assertEquals("Radiohead", tag.getFirst(FieldKey.ALBUM_ARTIST));
		assertEquals("Alternative Rock", tag.getFirst(FieldKey.GENRE));
		assertEquals("1997-06-16", tag.getFirst(FieldKey.YEAR));
		assertEquals("6", tag.getFirst(FieldKey.TRACK));
		assertEquals("12", tag.getFirst(FieldKey.TRACK_TOTAL));
		assertEquals("1", tag.getFirst(FieldKey.DISC_NO));
		assertEquals("2", tag.getFirst(FieldKey.DISC_TOTAL));
		assertEquals("recording-id", tag.getFirst(FieldKey.MUSICBRAINZ_TRACK_ID));
		assertEquals(1, tag.getArtworkList().size());
		assertTrue(file.length() > size);
	}

	@Test
	public void tagsThatTheMatchDoesNotKnowAreKept() throws Exception {
		File file = mp3("song.mp3");
		AudioTags.write(file, TRACK, null);

		// a match by fingerprint without album
		AudioTags.write(file, new AudioTrack("Radiohead", "Karma Police (Live)", null, "AcoustID"), null);

		Tag tag = AudioFileIO.read(file).getTag();
		assertEquals("Karma Police (Live)", tag.getFirst(FieldKey.TITLE));
		assertEquals("OK Computer", tag.getFirst(FieldKey.ALBUM));
		assertEquals("6", tag.getFirst(FieldKey.TRACK));
	}

	@Test
	public void tagsOfAWavFile() throws Exception {
		File file = wav("song.wav");
		AudioTags.write(file, new AudioTrack("Queen", "Bohemian Rhapsody", "A Night at the Opera", null, null, null, new SimpleDate(1975, 1, 1), null, null, 11, null, null, "MusicBrainz"), null);

		Tag tag = AudioFileIO.read(file).getTag();
		assertEquals("Queen", tag.getFirst(FieldKey.ARTIST));
		assertEquals("Bohemian Rhapsody", tag.getFirst(FieldKey.TITLE));
		assertEquals("A Night at the Opera", tag.getFirst(FieldKey.ALBUM));
		assertEquals("1975", tag.getFirst(FieldKey.YEAR));
		assertEquals("11", tag.getFirst(FieldKey.TRACK));
	}

}
