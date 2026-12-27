package dev.davamu.filebotpro.util;

import static dev.davamu.filebotpro.Logging.*;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.Callable;
import java.util.function.LongConsumer;
import java.util.function.LongSupplier;

import com.sun.jna.Library;
import com.sun.jna.Native;
import com.sun.jna.Platform;
import com.sun.jna.Pointer;

/**
 * Tells how much of a file has been copied while the system copies it
 */
public final class CopyProgress implements AutoCloseable {

	private static final int INTERVAL = 200; // milliseconds

	private static final ThreadLocal<CopyProgress> CURRENT = new ThreadLocal<CopyProgress>();

	/**
	 * @param listener
	 *            is called with the number of bytes that the operation has copied so far, on another thread
	 */
	public static <T> T track(LongConsumer listener, Callable<T> operation) throws Exception {
		try (CopyProgress progress = new CopyProgress(listener)) {
			CURRENT.set(progress);
			return operation.call();
		} finally {
			CURRENT.remove();
		}
	}

	interface Copy {
		void run() throws java.io.IOException;
	}

	/**
	 * @param file
	 *            file that the system writes to
	 */
	static void copy(Path file, long size, Copy copy) throws java.io.IOException {
		CopyProgress progress = CURRENT.get();
		if (progress == null || size <= 0) {
			copy.run();
			return;
		}

		progress.start(getCounter(file), size);
		try {
			copy.run();
			progress.finish(size);
		} finally {
			progress.start(null, 0);
		}
	}

	private final LongConsumer listener;
	private final Thread thread;

	private long done = 0;
	private LongSupplier counter;
	private long size;

	private CopyProgress(LongConsumer listener) {
		this.listener = listener;
		this.thread = new Thread(this::watch, "CopyProgress");
		this.thread.setDaemon(true);
		this.thread.start();
	}

	private synchronized void start(LongSupplier counter, long size) {
		this.counter = counter;
		this.size = size;
	}

	private synchronized void finish(long size) {
		this.counter = null;
		this.done += size;
		listener.accept(done);
	}

	private void watch() {
		try {
			while (true) {
				Thread.sleep(INTERVAL);
				synchronized (this) {
					if (counter != null) {
						listener.accept(done + Math.max(0, Math.min(size, counter.getAsLong())));
					}
				}
			}
		} catch (InterruptedException e) {
			// done
		}
	}

	@Override
	public void close() {
		thread.interrupt();
	}

	private static LongSupplier getCounter(Path file) {
		// Windows gives the file its full size at once, but it counts what this process writes, and hardly anything else is written meanwhile
		if (Platform.isWindows()) {
			long start = getBytesWritten();
			return () -> getBytesWritten() - start;
		}

		return () -> {
			try {
				return Files.size(file);
			} catch (java.io.IOException e) {
				return 0;
			}
		};
	}

	private static long getBytesWritten() {
		try {
			// IO_COUNTERS: read, write and other operations, and then the number of bytes of each
			long[] counters = new long[6];
			return Kernel32.INSTANCE.GetProcessIoCounters(Kernel32.INSTANCE.GetCurrentProcess(), counters) ? counters[4] : 0;
		} catch (LinkageError e) {
			debug.finest(e::toString);
			return 0;
		}
	}

	private interface Kernel32 extends Library {

		Kernel32 INSTANCE = Native.load("kernel32", Kernel32.class);

		Pointer GetCurrentProcess();

		boolean GetProcessIoCounters(Pointer process, long[] counters);
	}

}
