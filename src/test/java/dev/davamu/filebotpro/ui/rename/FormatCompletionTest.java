package dev.davamu.filebotpro.ui.rename;

import static java.util.stream.Collectors.*;
import static org.junit.jupiter.api.Assertions.*;

import java.lang.reflect.Method;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

import org.junit.jupiter.api.Test;

import dev.davamu.filebotpro.format.Define;
import dev.davamu.filebotpro.format.ExpressionFormat;
import dev.davamu.filebotpro.format.MediaBindingBean;

/**
 * The suggestions of the format editor list every binding, so a new binding needs a line in FormatCompletion.tsv (and in the bindings page of the documentation)
 */
public class FormatCompletionTest {

	@Test
	public void everyBindingIsSuggested() {
		Set<String> bindings = new TreeSet<String>();
		for (Method method : MediaBindingBean.class.getMethods()) {
			Define define = method.getAnnotation(Define.class);
			if (define != null) {
				bindings.addAll(List.of(define.value()));
			}
		}
		bindings.remove(Define.undefined);

		Set<String> suggested = FormatCompletion.readSuggestions().stream().filter(row -> row[0].equals(FormatCompletion.BINDING)).map(row -> row[1]).collect(toCollection(TreeSet::new));

		assertEquals(bindings, suggested);
	}

	@Test
	public void everySuggestionHasADescription() {
		for (String[] row : FormatCompletion.readSuggestions()) {
			assertFalse(row[1].isBlank());
			assertFalse(row[2].isBlank(), row[1] + ": description");
		}
	}

	@Test
	public void methodsAndFunctionsCompile() throws Exception {
		for (String[] row : FormatCompletion.readSuggestions()) {
			if (row[0].equals(FormatCompletion.METHOD)) {
				new ExpressionFormat("{n." + row[1] + "}");
			} else if (row[0].equals(FormatCompletion.FUNCTION)) {
				new ExpressionFormat("{" + row[1] + "}");
			}
		}
	}

	@Test
	public void onlyInsideExpressions() {
		assertTrue(FormatCompletion.isExpression("{"));
		assertTrue(FormatCompletion.isExpression("{n} - {"));
		assertTrue(FormatCompletion.isExpression("{any{vf}{"));
		assertTrue(FormatCompletion.isExpression("Movies/{n."));

		assertFalse(FormatCompletion.isExpression(""));
		assertFalse(FormatCompletion.isExpression("Movies/"));
		assertFalse(FormatCompletion.isExpression("{n} - "));
		assertFalse(FormatCompletion.isExpression("} "));
	}

}
