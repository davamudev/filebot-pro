package dev.davamu.filebotpro;

import static dev.davamu.filebotpro.Logging.*;

import java.io.File;
import java.io.IOException;
import java.nio.file.FileSystemException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.AbstractMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import com.sun.jna.Platform;

import dev.davamu.filebotpro.platform.bsd.ExtAttrView;
import dev.davamu.filebotpro.platform.mac.MacXattrView;
import dev.davamu.filebotpro.util.DefaultXattrView;
import dev.davamu.filebotpro.util.PlainFileXattrView;
import dev.davamu.filebotpro.util.XattrView;

public class MetaAttributeView extends AbstractMap<String, String> {

	private final boolean FORCE_XATTR_STORE = System.getProperty("dev.davamu.filebotpro.xattr.store") != null;

	private XattrView fs;

	public MetaAttributeView(File file) throws IOException {
		// resolve symlinks (only the file itself, since the OS follows linked parent folders anyway, and toRealPath() for
		// every file is slow on macOS and network shares)
		Path path = file.toPath();
		path = Files.isSymbolicLink(path) ? path.toRealPath() : path.toAbsolutePath();
		if (!Files.exists(path)) {
			throw new NoSuchFileException(path.toString());
		}

		if (FORCE_XATTR_STORE) {
			fs = new PlainFileXattrView(path);
		} else if (Platform.isWindows() || Platform.isLinux()) {
			fs = new DefaultXattrView(path);
		} else if (Platform.isMac()) {
			fs = new MacXattrView(path);
		} else if (Platform.isFreeBSD() || Platform.isOpenBSD() || Platform.isNetBSD()) {
			fs = new ExtAttrView(path);
		} else {
			fs = new DefaultXattrView(path);
		}
	}

	MetaAttributeView(XattrView fs) {
		this.fs = fs;
	}

	@Override
	public String get(Object key) {
		return get(key.toString());
	}

	public String get(String key) {
		try {
			return fs.read(key);
		} catch (IOException e) {
			debug.warning(e::toString);
		}
		return null;
	}

	@Override
	public String put(String key, String value) {
		try {
			if (value == null || value.isEmpty()) {
				try {
					fs.delete(key);
				} catch (FileSystemException e) {
					// nothing to delete if there is no such attribute, which Windows and Linux say in different ways
					if (fs.list().contains(key)) {
						throw e;
					}
				}
			} else {
				fs.write(key, value);
			}
		} catch (IOException e) {
			throw new RuntimeException(e);
		}

		return null; // since we don't know the old value
	}

	@Override
	public void clear() {
		try {
			for (String key : fs.list()) {
				fs.delete(key);
			}
		} catch (IOException e) {
			throw new RuntimeException(e);
		}
	}

	public List<String> list() throws IOException {
		return fs.list();
	}

	@Override
	public Set<Entry<String, String>> entrySet() {
		try {
			Set<Entry<String, String>> entries = new LinkedHashSet<Entry<String, String>>();
			for (String name : list()) {
				entries.add(new AttributeEntry(name));
			}
			return entries;
		} catch (IOException e) {
			throw new RuntimeException(e);
		}
	}

	private class AttributeEntry implements Entry<String, String> {

		private final String name;

		public AttributeEntry(String name) {
			this.name = name;
		}

		@Override
		public String getKey() {
			return name;
		}

		@Override
		public String getValue() {
			return get(name);
		}

		@Override
		public String setValue(String value) {
			return put(name, value);
		}

		@Override
		public String toString() {
			return getKey() + "=" + getValue();
		}
	}

}
