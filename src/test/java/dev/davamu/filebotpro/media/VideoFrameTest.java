package dev.davamu.filebotpro.media;

import static org.junit.jupiter.api.Assertions.*;

import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import javax.imageio.ImageIO;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Pictures from videos are taken with FFmpeg, which may not be installed
 */
public class VideoFrameTest {

	@TempDir
	Path folder;

	private final String previous = System.getProperty(VideoFrame.FFMPEG);

	@AfterEach
	public void restore() {
		if (previous == null) {
			System.clearProperty(VideoFrame.FFMPEG);
		} else {
			System.setProperty(VideoFrame.FFMPEG, previous);
		}
	}

	/**
	 * A program that takes the arguments of FFmpeg and writes the given picture to the last one
	 */
	private File stub(File picture) throws IOException {
		boolean windows = File.separatorChar == '\\';
		File stub = folder.resolve(windows ? "ffmpeg-stub.cmd" : "ffmpeg-stub").toFile();

		if (windows) {
			Files.writeString(stub.toPath(), "@echo off\r\n:next\r\nif \"%~2\"==\"\" goto done\r\nshift\r\ngoto next\r\n:done\r\ncopy /y \"" + picture.getPath() + "\" \"%~1\" >nul\r\n");
		} else {
			Files.writeString(stub.toPath(), "#!/bin/sh\nfor last; do :; done\ncp '" + picture.getPath() + "' \"$last\"\n");
			stub.setExecutable(true);
		}
		return stub;
	}

	@Test
	public void aTenthOfTheWayIn() {
		assertEquals(120, VideoFrame.getPosition(1200.0));
		assertEquals(600, VideoFrame.getPosition(4 * 3600.0));
		assertEquals(1, VideoFrame.getPosition(4.0));
		assertEquals(60, VideoFrame.getPosition(null));
	}

	@Test
	public void theCommandSeeksBeforeItReads() {
		System.setProperty(VideoFrame.FFMPEG, "ffmpeg");
		List<String> command = VideoFrame.getCommand(new File("Movie.mkv"), 12.5, new File("out.jpg"));

		assertEquals(List.of("ffmpeg", "-v", "error", "-ss", "12.500", "-i", "Movie.mkv", "-frames:v", "1", "-q:v", "2", "-y", "out.jpg"), command);

		// a file name that looks like an option
		assertEquals("." + File.separator + "-movie.mkv", VideoFrame.getCommand(new File("-movie.mkv"), 0, new File("out.jpg")).get(6));
	}

	@Test
	public void notInstalled() {
		System.setProperty(VideoFrame.FFMPEG, folder.resolve("nothing-here").toString());
		assertFalse(VideoFrame.isAvailable());
	}

	@Test
	public void thePictureThatFFmpegWrites() throws Exception {
		File picture = folder.resolve("picture.jpg").toFile();
		ImageIO.write(new BufferedImage(32, 18, BufferedImage.TYPE_INT_RGB), "jpg", picture);

		File video = Files.writeString(folder.resolve("Movie (2020).mkv"), "not really a video").toFile();

		System.setProperty(VideoFrame.FFMPEG, stub(picture).getPath());
		assertTrue(VideoFrame.isAvailable());

		BufferedImage frame = VideoFrame.read(video);
		assertEquals(32, frame.getWidth());
		assertEquals(18, frame.getHeight());
	}

	@Test
	public void noPictureIsAnError() throws Exception {
		// a program that writes nothing
		File empty = folder.resolve("empty.jpg").toFile();
		Files.write(empty.toPath(), new byte[0]);
		File video = Files.writeString(folder.resolve("Movie.mkv"), "x").toFile();

		System.setProperty(VideoFrame.FFMPEG, stub(empty).getPath());
		assertThrows(IOException.class, () -> VideoFrame.read(video));
	}

}
