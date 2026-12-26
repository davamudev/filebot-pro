package dev.davamu.filebotpro.ui.subtitle;

import static org.junit.jupiter.api.Assertions.*;

import java.text.ParseException;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * What the user types for the delay of subtitles
 */
public class SubtitleTimingDialogTest {

	@ParameterizedTest
	@CsvSource(delimiter = '|', value = { "1.5 | 1.5", "1,5 | 1.5", "-2.500 | -2.5", "-2,500 | -2.5", "+3 | 3", " 0.25 | 0.25", ".5 | 0.5", "2. | 2" })
	public void seconds(String text, double seconds) throws Exception {
		assertEquals(seconds, SubtitleTimingDialog.parseSeconds(text));
	}

	@ParameterizedTest
	@ValueSource(strings = { "", "abc", "1.500,25", "1 5", "--1", "1.5x", "." })
	public void notANumber(String text) {
		assertThrows(ParseException.class, () -> SubtitleTimingDialog.parseSeconds(text));
	}

	@Test
	public void editor() throws Exception {
		javax.swing.JSpinner spinner = new javax.swing.JSpinner(new javax.swing.SpinnerNumberModel(0d, -36000d, 36000d, 0.1d));
		SubtitleTimingDialog.SecondsEditor editor = new SubtitleTimingDialog.SecondsEditor(spinner);
		spinner.setEditor(editor);
		for (String text : new String[] { "1.5", "1,5" }) {
			spinner.setValue(0d);
			editor.getTextField().setText(text);
			spinner.commitEdit();
			assertEquals(1.5, spinner.getValue());
		}
	}

}
