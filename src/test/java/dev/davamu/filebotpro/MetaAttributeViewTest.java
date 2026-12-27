package dev.davamu.filebotpro;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.nio.file.FileSystemException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import dev.davamu.filebotpro.util.XattrView;

public class MetaAttributeViewTest {

	/**
	 * Attributes as on Linux, which does not say that there is no such attribute, but only that it cannot be deleted
	 */
	private static class LinuxView implements XattrView {

		final Map<String, String> values = new LinkedHashMap<String, String>(Map.of("metadata", "{}"));
		boolean readOnly = false;

		@Override
		public List<String> list() {
			return new ArrayList<String>(values.keySet());
		}

		@Override
		public String read(String key) {
			return values.get(key);
		}

		@Override
		public void write(String key, String value) {
			values.put(key, value);
		}

		@Override
		public void delete(String key) throws IOException {
			if (readOnly || values.remove(key) == null) {
				throw new FileSystemException("movie.mkv", null, "Unable to delete extended attribute '" + key + "'");
			}
		}
	}

	@Test
	public void attributesThatAreNotThere() {
		LinuxView attributes = new LinuxView();
		MetaAttributeView view = new MetaAttributeView(attributes);
		view.put("filename", null);
		view.put("metadata", null);
		assertEquals(Map.of(), attributes.values);
	}

	@Test
	public void attributesThatCannotBeDeleted() {
		LinuxView attributes = new LinuxView();
		attributes.readOnly = true;
		assertThrows(RuntimeException.class, () -> new MetaAttributeView(attributes).put("metadata", null));
	}

}
