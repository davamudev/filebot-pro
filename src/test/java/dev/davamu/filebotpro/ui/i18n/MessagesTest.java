package dev.davamu.filebotpro.ui.i18n;

import static java.nio.charset.StandardCharsets.*;
import static org.junit.jupiter.api.Assertions.*;

import java.io.InputStreamReader;
import java.io.StringReader;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JTable;
import javax.swing.JTextField;
import javax.swing.border.TitledBorder;

import org.junit.jupiter.api.Test;

/**
 * Texts are looked up as they are written in the code; what the catalog does not know stays as it is
 */
public class MessagesTest {

	private static Messages messages(String catalog) throws Exception {
		return new Messages("es", Messages.read(new StringReader(catalog)));
	}

	private static final String CATALOG = "# comment\n\nClose\nCerrar\n\nFind\nBuscar\n\nRename\nRenombrar\n\n%d files\n%d archivos\n\nMoved [%s] to the trash\n[%s] se ha movido a la papelera\n\nApplied %s to %d files\nSe ha aplicado %2$d veces %1$s\n\nGo to %s\nIr a %s\n\nLine one\\nLine two\nUno\\nDos\n";

	@Test
	public void exactTexts() throws Exception {
		Messages m = messages(CATALOG);

		assertEquals("Cerrar", m.translate("Close"));
		assertEquals("Uno\nDos", m.translate("Line one\nLine two"));

		// not in the catalog: file names, titles, other words
		assertEquals("Closed", m.translate("Closed"));
		assertEquals("close", m.translate("close"));
		assertEquals("Movie (2020).mkv", m.translate("Movie (2020).mkv"));
		assertEquals("", m.translate(""));
		assertNull(m.translate(null));
		assertEquals("1 / 2", m.translate("1 / 2"));
	}

	@Test
	public void sameTextWithAColonOrDots() throws Exception {
		Messages m = messages(CATALOG);

		assertEquals("Buscar:", m.translate("Find:"));
		assertEquals("Buscar…", m.translate("Find…"));
		assertEquals("Buscar...", m.translate("Find..."));
		assertEquals(" Renombrar ", m.translate(" Rename "));
	}

	@Test
	public void textsWithValues() throws Exception {
		Messages m = messages(CATALOG);

		assertEquals("12 archivos", m.translate("12 files"));
		assertEquals("[a.mkv] se ha movido a la papelera", m.translate("Moved [a.mkv] to the trash"));
		assertEquals("Se ha aplicado 3 veces [cover]", m.translate("Applied [cover] to 3 files"));

		// a value that is a text of the catalog itself
		assertEquals("Ir a Renombrar", m.translate("Go to Rename"));

		// a number is expected
		assertEquals("some files", m.translate("some files"));
	}

	@Test
	public void formattedTexts() throws Exception {
		Messages m = messages(CATALOG);

		assertEquals("<html><b>Cerrar</b><br>12 archivos</html>", m.translate("<html><b>Close</b><br>12 files</html>"));
		assertEquals("<html><div style='width:300px'>Renombrar</div></html>", m.translate("<html><div style='width:300px'>Rename</div></html>"));
		assertEquals("<html><b>Movie.mkv</b></html>", m.translate("<html><b>Movie.mkv</b></html>"));
	}

	@Test
	public void englishChangesNothing() {
		Messages m = Messages.load("en");

		assertTrue(m.isEmpty());
		assertEquals("Close", m.translate("Close"));
		assertTrue(Messages.load("xx").isEmpty());
	}

	@Test
	public void theSpanishCatalogIsWellFormed() throws Exception {
		Map<String, String> catalog;
		try (InputStreamReader reader = new InputStreamReader(Messages.class.getResourceAsStream("messages_es.txt"), UTF_8)) {
			catalog = Messages.read(reader);
		}

		assertTrue(catalog.size() > 500, "entries: " + catalog.size());

		Pattern placeholder = Pattern.compile("%(?:\\d+\\$)?[sd]");
		catalog.forEach((english, spanish) -> {
			assertFalse(spanish.isBlank(), english);

			// the same values on both sides
			Matcher a = placeholder.matcher(english);
			Matcher b = placeholder.matcher(spanish);
			int values = 0;
			while (a.find()) {
				values++;
			}
			while (b.find()) {
				values--;
			}
			assertEquals(0, values, english);

			// and the same line breaks and closing tags
			assertEquals(english.split("\n").length, spanish.split("\n").length, english);
			assertEquals(english.contains("</"), spanish.contains("</"), english);
		});

		Messages m = new Messages("es", catalog);
		assertEquals("Renombrar", m.translate("Rename"));
		assertEquals("3 archivos  ·  1 nombre nuevo", m.translate("3 files  ·  1 new name"));
		assertEquals("Acerca de FileBot Pro", m.translate("About FileBot Pro"));
		assertEquals("Carpeta de entrada:", m.translate("Input Folder:"));
		assertEquals("Ir a Renombrar", m.translate("Go to Rename"));
		assertEquals("Hilos para sumas de verificación y búsquedas: abc no es un número", m.translate("Threads for checksums and lookups: abc is not a number"));
		assertEquals("Apariencia: Oscuro", m.translate("Appearance: Dark"));
		assertEquals("Color de acento: Azul", m.translate("Accent Color: Blue"));
		assertEquals("Examinar: Guardar esos datos en una carpeta", m.translate("Browse for Keep that data in a folder"));
		assertEquals("Temporada 3", m.translate("Season 3"));
	}

	/**
	 * Run with a Spanish catalog (the tests themselves run in English)
	 */
	private static void inSpanish(Runnable test) throws Exception {
		Messages previous = Translator.catalog;
		Translator.catalog = messages(CATALOG);
		try {
			test.run();
		} finally {
			Translator.catalog = previous;
		}
	}

	@Test
	public void theInterfaceIsTranslated() throws Exception {
		inSpanish(() -> {
			JPanel panel = new JPanel();
			JLabel label = new JLabel("Close");
			JButton button = new JButton("Rename");
			button.setToolTipText("Find");
			JTextField field = new JTextField();
			field.putClientProperty("JTextField.placeholderText", "Find");
			JTable table = new JTable(new Object[0][0], new Object[] { "Close", "Movie.mkv" });
			panel.setBorder(new TitledBorder("Rename"));
			javax.swing.JComboBox<String> choices = new javax.swing.JComboBox<String>(new String[] { "Close", "Other" });
			panel.add(label);
			panel.add(button);
			panel.add(field);
			panel.add(table);
			panel.add(choices);

			Translator.translate(panel);

			assertEquals("Cerrar", label.getText());
			assertEquals("Renombrar", button.getText());
			assertEquals("Buscar", button.getToolTipText());
			assertEquals("Buscar", field.getClientProperty("JTextField.placeholderText"));
			assertEquals("Cerrar", table.getColumnModel().getColumn(0).getHeaderValue());
			assertEquals("Movie.mkv", table.getColumnModel().getColumn(1).getHeaderValue());
			assertEquals("Renombrar", ((TitledBorder) panel.getBorder()).getTitle());

			// the choices of a selector are shown translated, the values stay what they are
			JLabel item = (JLabel) choices.getRenderer().getListCellRendererComponent(new javax.swing.JList<String>(), "Close", 0, false, false);
			assertEquals("Cerrar", item.getText());
			assertEquals("Close", choices.getItemAt(0));
		});
	}

	@Test
	public void cellsShowDataAsItIs() throws Exception {
		inSpanish(() -> {
			// a renderer made of several parts, as lists of search results use: it is put together before it is used
			JPanel renderer = new JPanel();
			JLabel title = new JLabel();
			renderer.add(title);
			Translator.translate(renderer);

			// then it is given a movie called Close to paint
			title.setText("Close");
			assertEquals("Close", title.getText());

			// a selector that offers data
			javax.swing.JComboBox<String> history = new javax.swing.JComboBox<String>(new String[] { "Close" });
			history.putClientProperty(Translator.KEEP, Boolean.TRUE);
			Translator.translate(history);
			JLabel item = (JLabel) history.getRenderer().getListCellRendererComponent(new javax.swing.JList<String>(), "Close", 0, false, false);
			assertEquals("Close", item.getText());
		});
	}

	@Test
	public void dataIsNeverTranslated() {
		// a movie called Time in a list must not be shown as Hora: cells are skipped, and so is what a component keeps
		javax.swing.JList<String> list = new javax.swing.JList<String>(new String[] { "Time" });
		JLabel renderer = new JLabel("Time");
		javax.swing.CellRendererPane cells = new javax.swing.CellRendererPane();
		list.add(cells);
		cells.add(renderer);

		JPanel card = new JPanel();
		card.putClientProperty(Translator.KEEP, Translator.ALL);
		JLabel title = new JLabel("Close");
		card.add(title);

		javax.swing.JTabbedPane tabs = new javax.swing.JTabbedPane();
		tabs.putClientProperty(Translator.KEEP, Boolean.TRUE);
		tabs.addTab("Rename", new JLabel("Close"));

		Translator.translate(list);
		Translator.translate(card);
		Translator.translate(tabs);

		assertEquals("Time", renderer.getText());
		assertNull(renderer.getClientProperty("Translator.source"));
		assertNull(title.getClientProperty("Translator.source"));
		assertEquals("Rename", tabs.getTitleAt(0));

		// inside the tabs the interface goes on
		assertNotNull(((JLabel) tabs.getComponentAt(0)).getClientProperty("Translator.source"));
	}

	@Test
	public void componentsShowTheTranslation() {
		// the catalog of this run is English (the tests run in English), so translate by hand what the translator would
		JPanel panel = new JPanel();
		JLabel label = new JLabel("Close");
		JButton button = new JButton("Rename");
		button.setToolTipText("Close");
		JTextField field = new JTextField();
		field.putClientProperty("JTextField.placeholderText", "Find");
		JTable table = new JTable(new Object[0][0], new Object[] { "Close", "Other" });
		panel.setBorder(new TitledBorder("Rename"));
		panel.add(label);
		panel.add(button);
		panel.add(field);
		panel.add(table);

		// nothing changes in English
		Translator.translate(panel);
		assertEquals("Close", label.getText());
		assertEquals("Rename", button.getText());
		assertEquals("Close", table.getColumnModel().getColumn(0).getHeaderValue());
	}

	@Test
	public void languageNames() throws Exception {
		Messages m = messages("All Languages\nTodos los idiomas\n\nBrazilian Portuguese\nPortugués de Brasil\n");

		// names of Java for plain languages, without the country
		assertEquals("Alemán", m.nameOf(dev.davamu.filebotpro.Language.getLanguage("de")));
		assertEquals("Español", m.nameOf(dev.davamu.filebotpro.Language.getLanguage("es")));
		assertEquals("Noruego", m.nameOf(dev.davamu.filebotpro.Language.getLanguage("no")));

		// regional languages and the default item come from the catalog
		assertEquals("Portugués de Brasil", m.nameOf(dev.davamu.filebotpro.Language.getLanguage("pb")));
		assertEquals("Todos los idiomas", m.nameOf(dev.davamu.filebotpro.ui.LanguageComboBoxModel.ALL_LANGUAGES));
		assertEquals("Romanized Japanese", m.nameOf(dev.davamu.filebotpro.Language.getLanguage("x-jat")));

		// in English as they are
		assertEquals("German", new Messages("en", Map.of()).nameOf(dev.davamu.filebotpro.Language.getLanguage("de")));
	}

}
