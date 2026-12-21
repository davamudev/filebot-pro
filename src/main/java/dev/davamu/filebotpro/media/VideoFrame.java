package dev.davamu.filebotpro.media;

import static dev.davamu.filebotpro.Execute.*;
import static dev.davamu.filebotpro.Logging.*;

import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import javax.imageio.ImageIO;

import dev.davamu.filebotpro.Execute;
import dev.davamu.filebotpro.mediainfo.MediaInfo;
import dev.davamu.filebotpro.mediainfo.MediaInfo.StreamKind;

/**
 * A picture taken from a video with FFmpeg, for videos that have no poster. FFmpeg is not part of the application: it is used if it is installed.
 */
public final class VideoFrame {

	public static final String FFMPEG = "dev.davamu.filebotpro.media.ffmpeg";

	public static String getFFmpeg() {
		return System.getProperty(FFMPEG, "ffmpeg");
	}

	/**
	 * @return true if FFmpeg has been found (in the folder of native tools, on the PATH, or where the user says it is)
	 */
	public static boolean isAvailable() {
		String path = System.getProperty(FFMPEG);
		if (path != null && !path.isBlank()) {
			return new File(path).isFile();
		}
		return Execute.which("ffmpeg") != null;
	}

	/**
	 * Seconds into the video to take the picture at: a tenth of the way in, past the opening credits and before anything that gives the story away
	 */
	static double getPosition(Double durationSeconds) {
		if (durationSeconds == null || durationSeconds <= 0) {
			return 60;
		}
		return Math.max(1, Math.min(durationSeconds * 0.1, 600));
	}

	static List<String> getCommand(File video, double position, File output) {
		List<String> command = new ArrayList<String>();
		command.add(getFFmpeg());
		command.add("-v");
		command.add("error");
		command.add("-ss");
		command.add(String.format(Locale.ROOT, "%.3f", position));
		command.add("-i");
		command.add(EmbeddedTags.argument(video));
		command.add("-frames:v");
		command.add("1");
		command.add("-q:v");
		command.add("2");
		command.add("-y");
		command.add(output.getPath());
		return command;
	}

	public static BufferedImage read(File video) throws IOException {
		File output = File.createTempFile("frame", ".jpg");
		try {
			// a video that is shorter than expected has no picture there: take the first one
			for (double position : new double[] { getPosition(getDuration(video)), 0 }) {
				output.delete();
				try {
					execute(getCommand(video, position, output), null);
				} catch (IOException e) {
					debug.warning(() -> String.format("ffmpeg: %s", e.getMessage()));
				}

				if (output.length() > 0) {
					BufferedImage image = ImageIO.read(output);
					if (image != null) {
						return image;
					}
				}
			}
			throw new IOException("FFmpeg could not read a picture from " + video.getName());
		} finally {
			output.delete();
		}
	}

	private static Double getDuration(File video) {
		try {
			List<Map<String, String>> general = MediaInfo.snapshot(video).get(StreamKind.General);
			String millis = general == null || general.isEmpty() ? null : general.get(0).get("Duration");
			return millis == null || millis.isBlank() ? null : Double.parseDouble(millis) / 1000;
		} catch (Throwable e) {
			// no media parser, or a file it cannot read
			return null;
		}
	}

	private VideoFrame() {
		throw new UnsupportedOperationException();
	}

}
