package dev.davamu.filebotpro.ui.rename;

import static dev.davamu.filebotpro.Logging.*;
import static dev.davamu.filebotpro.util.ui.SwingUI.*;
import static java.nio.charset.StandardCharsets.*;

import java.awt.Color;
import java.awt.Component;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.List;
import java.util.logging.Level;

import javax.swing.BorderFactory;
import javax.swing.DefaultListCellRenderer;
import javax.swing.JList;
import javax.swing.UIManager;
import javax.swing.text.BadLocationException;
import javax.swing.text.JTextComponent;

import org.fife.ui.autocomplete.AutoCompletion;
import org.fife.ui.autocomplete.BasicCompletion;
import org.fife.ui.autocomplete.Completion;
import org.fife.ui.autocomplete.DefaultCompletionProvider;
import org.fife.ui.autocomplete.DescWindowVisibility;

import com.formdev.flatlaf.util.UIScale;

/**
 * Suggestions for format expressions: the bindings inside { }, and the usual methods after a dot. They show up while typing or with Ctrl+Space.
 */
public class FormatCompletion extends DefaultCompletionProvider {

	public static final String BINDING = "binding";
	public static final String METHOD = "method";
	public static final String FUNCTION = "function";

	private final List<Completion> values = new ArrayList<Completion>();
	private final List<Completion> methods = new ArrayList<Completion>();

	public FormatCompletion() {
		for (String[] row : readSuggestions()) {
			BasicCompletion completion = new BasicCompletion(this, row[1], row[2], row[3]);
			(METHOD.equals(row[0]) ? methods : values).add(completion);
		}

		// suggest while typing a name, and right after { or a dot
		setAutoActivationRules(true, "{.");
	}

	/**
	 * Rows of FormatCompletion.tsv: kind, text, description and example
	 */
	public static List<String[]> readSuggestions() {
		List<String[]> rows = new ArrayList<String[]>();

		try (BufferedReader reader = new BufferedReader(new InputStreamReader(FormatCompletion.class.getResourceAsStream("FormatCompletion.tsv"), UTF_8))) {
			for (String line = reader.readLine(); line != null; line = reader.readLine()) {
				if (line.isBlank() || line.startsWith("#")) {
					continue;
				}

				String[] row = line.split("\t", -1);
				rows.add(new String[] { row[0], row[1], row.length > 2 ? row[2] : "", row.length > 3 ? row[3] : "" });
			}
		} catch (Exception e) {
			debug.log(Level.WARNING, e, e::toString);
		}

		return rows;
	}

	/**
	 * One line for each suggestion: the text that is inserted, what it is and an example
	 */
	private static class SuggestionRenderer extends DefaultListCellRenderer {

		@Override
		public Component getListCellRendererComponent(JList<?> list, Object value, int index, boolean isSelected, boolean cellHasFocus) {
			super.getListCellRendererComponent(list, value, index, isSelected, cellHasFocus);

			if (value instanceof BasicCompletion) {
				BasicCompletion completion = (BasicCompletion) value;
				String example = completion.getSummary();

				// details in the muted color of the theme, unless the row is selected
				Color muted = isSelected ? getForeground() : UIManager.getColor("Label.disabledForeground");
				String color = String.format("#%06x", (muted == null ? getForeground() : muted).getRGB() & 0xFFFFFF);

				StringBuilder html = new StringBuilder("<html><nobr><b>").append(escapeHTML(completion.getReplacementText())).append("</b>");
				html.append("&nbsp;&nbsp;<span style='color:").append(color).append("'>").append(escapeHTML(completion.getShortDescription()));
				if (example != null && !example.isEmpty()) {
					html.append("&nbsp;&nbsp;<i>").append(escapeHTML(example)).append("</i>");
				}
				setText(html.append("</span></nobr></html>").toString());
			}

			setBorder(createPadding(3, 8, 3, 8));
			return this;
		}
	}

	@Override
	protected List<Completion> getCompletionsImpl(JTextComponent editor) {
		List<Completion> completions = new ArrayList<Completion>();

		try {
			String text = editor.getDocument().getText(0, editor.getCaretPosition());
			String prefix = getAlreadyEnteredText(editor);
			String before = text.substring(0, text.length() - prefix.length());

			// text outside of { } is taken as it is
			if (!isExpression(before)) {
				return completions;
			}

			for (Completion completion : before.endsWith(".") ? methods : values) {
				if (completion.getReplacementText().regionMatches(true, 0, prefix, 0, prefix.length())) {
					completions.add(completion);
				}
			}
		} catch (BadLocationException e) {
			debug.log(Level.WARNING, e, e::toString);
		}

		return completions;
	}

	/**
	 * @return true if the text ends inside of a { } expression that is still open
	 */
	static boolean isExpression(String text) {
		int level = 0;
		for (int i = 0; i < text.length(); i++) {
			char c = text.charAt(i);
			if (c == '{') {
				level++;
			} else if (c == '}' && level > 0) {
				level--;
			}
		}
		return level > 0;
	}

	public static AutoCompletion install(JTextComponent editor) {
		AutoCompletion completion = new AutoCompletion(new FormatCompletion());
		completion.setAutoActivationEnabled(true);
		completion.setAutoActivationDelay(150);
		completion.setAutoCompleteSingleChoices(false);
		completion.setParameterAssistanceEnabled(false);

		// everything fits in the list, so there is no second window with the description
		completion.setDescWindowVisibility(DescWindowVisibility.NEVER);
		completion.setListCellRenderer(new SuggestionRenderer());
		completion.setChoicesWindowSize(UIScale.scale(640), UIScale.scale(240));
		completion.install(editor);
		return completion;
	}

}
