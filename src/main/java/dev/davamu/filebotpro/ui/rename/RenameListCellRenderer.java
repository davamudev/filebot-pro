package dev.davamu.filebotpro.ui.rename;

import static dev.davamu.filebotpro.ui.ThemeSupport.*;
import static dev.davamu.filebotpro.util.FileUtilities.*;
import static dev.davamu.filebotpro.util.ui.SwingUI.*;

import java.awt.AlphaComposite;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Insets;
import java.awt.RenderingHints;
import java.awt.geom.Rectangle2D;
import java.awt.geom.RoundRectangle2D;
import java.io.File;
import java.util.ArrayList;
import java.util.List;

import javax.swing.DefaultListCellRenderer;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.UIManager;
import javax.swing.border.CompoundBorder;
import javax.swing.border.EmptyBorder;
import javax.swing.plaf.basic.BasicHTML;

import com.formdev.flatlaf.util.UIScale;

import dev.davamu.filebotpro.RememberedChoices.Choice;
import dev.davamu.filebotpro.ResourceManager;
import dev.davamu.filebotpro.media.DiscTitles;
import dev.davamu.filebotpro.media.SubtitleFolders;
import dev.davamu.filebotpro.similarity.Match;
import dev.davamu.filebotpro.ui.i18n.Messages;
import dev.davamu.filebotpro.ui.rename.RenameModel.FormattedFuture;
import dev.davamu.filebotpro.util.FileUtilities;
import dev.davamu.filebotpro.util.ui.DefaultFancyListCellRenderer;
import dev.davamu.filebotpro.util.ui.GradientStyle;
import dev.davamu.filebotpro.web.Episode;
import dev.davamu.filebotpro.web.EpisodeFormat;
import dev.davamu.filebotpro.web.Movie;
import net.miginfocom.swing.MigLayout;

class RenameListCellRenderer extends DefaultFancyListCellRenderer {

	private RenameModel renameModel;
	private String home;

	private TypeRenderer typeRenderer = new TypeRenderer();

	// in front of the name, so that a long name does not push it out of view
	private JLabel warning = new JLabel();

	private Color noMatchGradientBeginColor = new Color(0xB7B7B7);
	private Color noMatchGradientEndColor = new Color(0x9A9A9A);

	private Color warningGradientBeginColor = Color.RED;
	private Color warningGradientEndColor = new Color(0xDC143C);

	private TextColorizer textColorizer = new TextColorizer();

	public RenameListCellRenderer(RenameModel renameModel, File home) {
		super(new Insets(4, 7, 4, 7));

		this.renameModel = renameModel;
		this.home = home.getPath();

		setHighlightingEnabled(false);
		setLayout(new MigLayout("insets 0, fill", "align left", "align center"));
		this.add(typeRenderer, "gap rel:push, hidemode 3");
		this.add(warning, "split 2, hidemode 3", 0);
	}

	/**
	 * Details of the matched movie or episode (only data that is already known, no lookups)
	 */
	private static String getMatchToolTipText(Object value, File file, List<String> notes, String path) {
		StringBuilder html = new StringBuilder("<html>");
		for (String note : notes) {
			html.append(escapeHTML(note)).append("<br><br>");
		}

		if (value instanceof Movie) {
			Movie m = (Movie) value;
			html.append("<b>").append(escapeHTML(m.toString())).append("</b>");
			if (m.getAliasNames().length > 0) {
				appendLine(html, "AKA", String.join(" | ", m.getAliasNames()));
			}
			appendLine(html, "TheMovieDB", m.getTmdbId() > 0 ? m.getTmdbId() : null);
			appendLine(html, "IMDb", m.getImdbId() > 0 ? String.format("tt%07d", m.getImdbId()) : null);
		} else if (value instanceof Episode) {
			Episode e = (Episode) value;
			html.append("<b>").append(escapeHTML(String.valueOf(e.getSeriesName()))).append("</b>");
			appendLine(html, "Episode", EpisodeFormat.SeasonEpisode.formatSxE(e));
			appendLine(html, "Title", e.getTitle());
			appendLine(html, "Airdate", e.getAirdate());
			appendLine(html, "Runtime", e.getRuntime() != null && e.getRuntime() > 0 ? e.getRuntime() + " min" : null);
			appendLine(html, e.getSeriesInfo() == null ? "ID" : e.getSeriesInfo().getDatabase(), e.getSeriesInfo() == null ? null : e.getSeriesInfo().getId());
		} else {
			return notes.isEmpty() ? null : String.join(". ", notes);
		}

		// disc rip identified with TheDiscDB
		DiscTitles.Title disc = DiscTitles.getTitle(file);
		appendLine(html, "Disc", disc == null ? null : String.format("%s (disc %d, title %d)", disc, disc.getDisc(), disc.getIndex()));

		// the row only has the path in the output folder
		if (path != null) {
			html.append("<br><br>").append(escapeHTML(path));
		}

		return html.append("</html>").toString();
	}

	private static void appendLine(StringBuilder html, String label, Object value) {
		if (value != null) {
			html.append("<br>").append(escapeHTML(label)).append(": ").append(escapeHTML(value.toString()));
		}
	}

	@Override
	public Dimension getPreferredSize() {
		// force equals cell height for both lists
		Dimension dim = super.getPreferredSize();
		dim.height = UIScale.scale(28);
		return dim;
	}

	@Override
	public void configureListCellRendererComponent(JList list, Object value, int index, boolean isSelected, boolean cellHasFocus) {
		super.configureListCellRendererComponent(list, value, index, isSelected, cellHasFocus);

		// reset decoration / highlighting
		setOpaque(false);
		setIcon(null);
		setToolTipText(null);
		warning.setVisible(false);
		getAccessibleContext().setAccessibleName(value instanceof File ? ((File) value).getName() : String.valueOf(value));
		typeRenderer.setVisible(false);
		typeRenderer.setAlpha(1.0f);

		// render unmatched values differently
		if (!renameModel.hasComplement(index)) {
			if (isSelected) {
				setGradientColors(noMatchGradientBeginColor, noMatchGradientEndColor);
			} else {
				setForeground(noMatchGradientBeginColor);
				typeRenderer.setAlpha(0.5f);
			}
		}

		if (renameModel.preserveExtension() && index < renameModel.size() && renameModel.getMatch(index).getCandidate() != null) {
			typeRenderer.setText(plain(getType(renameModel.getMatch(index).getCandidate())));
			typeRenderer.setVisible(true);
		}

		if (value instanceof File) {
			// display file extension
			File file = (File) value;

			if (renameModel.preserveExtension()) {
				setText(plain(FileUtilities.getName(file)));
			} else {
				setText(isSelected || !renameModel.hasComplement(index) ? plain(formatPath(file)) : colorizePath(file, true));
			}
		} else if (value instanceof FormattedFuture) {
			// display progress icon
			FormattedFuture formattedFuture = (FormattedFuture) value;
			Match<Object, File> match = formattedFuture.getMatch();
			float matchProbablity = renameModel.getMatchProbability(index);

			List<String> notes = new ArrayList<String>(2);
			if (matchProbablity < 1) {
				notes.add(Messages.tr(match.getValue() instanceof Movie ? "Check this match: the title or the year does not fit the name of the file" : "Check this match: it does not fit the name of the file well"));
			}
			Choice choice = renameModel.getRemembered(index);
			if (choice != null) {
				notes.add(Messages.tr(String.format("Remembered choice for \"%s\": right-click to forget it", choice.name())));
			}
			if (notes.size() > 0) {
				// in the color of the text, since the row may be red
				warning.setIcon(ResourceManager.getIcon(matchProbablity < 1 ? "status.check" : "status.remembered"));
				warning.setForeground(getForeground());
				warning.setVisible(true);
				getAccessibleContext().setAccessibleName(value + ". " + String.join(". ", notes));
			}
			if (formattedFuture.isDone() && formattedFuture.isExistingFolder()) {
				notes.add(Messages.tr("In the folder that the series already has, and not in the one of the format"));
			}
			setToolTipText(getMatchToolTipText(match.getValue(), match.getCandidate(), notes, renameModel.getOutputFolder() == null || !formattedFuture.isDone() ? null : formattedFuture.toString()));

			if (formattedFuture.isDone() && !formattedFuture.isCancelled()) {
				if (!renameModel.preserveExtension() && renameModel.hasComplement(index)) {
					// absolute path mode
					File file = renameModel.getMatch(index).getCandidate();
					File path = resolveAbsolutePath(file.getParentFile(), formattedFuture.toString(), null);
					File name = getPathInOutputFolder(path);
					setText(isSelected || matchProbablity < 1 ? plain(formatPath(name)) : colorizePath(name, true, file));

					String ext = getExtension(path);
					typeRenderer.setText(ext != null ? ext.toLowerCase() : "MISSING EXTENSION");
					if (file.isDirectory()) {
						typeRenderer.setText("Folder");
					}
					typeRenderer.setVisible(true);
				} else {
					// relative name mode
					File path = getPathInOutputFolder(new File(formattedFuture.toString()));
					setText(isSelected || matchProbablity < 1 || !renameModel.hasComplement(index) ? plain(formatPath(path)) : colorizePath(path, !renameModel.preserveExtension(), renameModel.getMatch(index).getCandidate()));
				}
			} else {
				setText(plain(formattedFuture.preview())); // default text
			}

			switch (formattedFuture.getState()) {
			case PENDING:
				setIcon(ResourceManager.getIcon("worker.pending"));
				break;
			case STARTED:
				setIcon(ResourceManager.getIcon("worker.started"));
				break;
			default:
				break;
			}

			if (renameModel.hasComplement(index)) {
				setOpaque(true); // enable paint background
				setBackground(withAlpha(warningGradientBeginColor, (1 - matchProbablity) * 0.5f)); // alpha indicates match probability

				if (matchProbablity < 1) {
					if (isSelected) {
						setGradientColors(warningGradientBeginColor, warningGradientEndColor);

						if (formattedFuture.isComplexFormat()) {
							typeRenderer.setVisible(true);
							typeRenderer.setAlpha(1.0f);
							typeRenderer.setText(plain(formattedFuture.getMatch().getValue().toString()));
						}
					}
				}

				// check if files already exist
				FormattedFuture pathFuture = (FormattedFuture) value;
				if (pathFuture.isDone() && !pathFuture.isCancelled()) {
					File from = renameModel.getMatch(index).getCandidate();
					File video = SubtitleFolders.getVideo(from, match.getValue()); // subtitles in a Subs folder go next to their video
					File to = resolveAbsolutePath((video != null ? video : from).getParentFile(), pathFuture.toString(), renameModel.preserveExtension() ? getExtension(from) : null);
					if (equalsCaseSensitive(from, to)) {
						setIcon(ResourceManager.getIcon("dialog.continue"));
					} else if (to.exists() && !to.equals(from)) {
						setIcon(ResourceManager.getIcon("dialog.cancel")); // take into account that on Windows equals/exists is case-insensitive which we have to work around
					}
				}
			}
		}
	}

	private static final String ZERO_WIDTH_SPACE = String.valueOf((char) 0x200B);

	/**
	 * File names and titles are plain text, but Swing renders any text that starts with &lt;html&gt; as HTML (e.g. a file named &lt;html&gt;&lt;img src=...&gt;)
	 */
	protected static String plain(String text) {
		// a leading zero-width space keeps the text as is without showing anything
		return text != null && BasicHTML.isHTMLString(text) ? ZERO_WIDTH_SPACE + text : text;
	}

	/**
	 * The title of the list tells the output folder, so that there is room for the names in the rows
	 */
	private File getPathInOutputFolder(File path) {
		File folder = renameModel.getOutputFolder();
		if (folder == null || !path.isAbsolute() || !path.toPath().startsWith(folder.toPath())) {
			return path;
		}
		return folder.toPath().relativize(path.toPath()).toFile();
	}

	protected String formatPath(File file) {
		if (file.getPath().startsWith(home)) {
			return "~" + normalizePathSeparators(file.getPath().substring(home.length()));
		}
		return normalizePathSeparators(file.getPath());
	}

	protected String colorizePath(File file, boolean hasExtension) {
		return colorizePath(file, hasExtension, null);
	}

	/**
	 * @param original
	 *            file that is renamed: what the new name adds to its name and folders is emphasized, so that a wrong match stands out
	 */
	protected String colorizePath(File file, boolean hasExtension, File original) {
		StringBuilder html = new StringBuilder(256);
		textColorizer.colorizePath(html, new File(formatPath(file)), hasExtension, original == null ? null : TextColorizer.words(getPathTail(original)));
		return html.toString();
	}

	/**
	 * Name of the file and of the two folders above it (e.g. Series/Season 1/01.mkv), where the series or movie name usually is
	 */
	private static String getPathTail(File file) {
		StringBuilder path = new StringBuilder();
		for (int i = 0; i < 3 && file != null; i++, file = file.getParentFile()) {
			path.append(file.getName()).append('/');
		}
		return path.toString();
	}

	protected File resolveAbsolutePath(File targetDir, String path, String extension) {
		File f = new File(extension == null || extension.isEmpty() ? path : String.format("%s.%s", path, extension));
		if (!f.isAbsolute()) {
			f = new File(targetDir, f.getPath()); // resolve path against target folder
		}
		return f.getAbsoluteFile();
	}

	protected String getType(File file) {
		if (file.isDirectory()) {
			return "Folder";
		}

		String extension = getExtension(file);
		if (extension != null) {
			return extension.toLowerCase();
		}

		// some file with no extension
		return "File";
	}

	private static class TypeRenderer extends DefaultListCellRenderer {

		private final Insets margin = UIScale.scale(new Insets(0, 10, 0, 0));
		private final Insets padding = UIScale.scale(new Insets(0, 6, 0, 5));
		private final int arc = UIScale.scale(10);

		private float alpha = 1.0f;

		public TypeRenderer() {
			setOpaque(false);
			setBorder(new CompoundBorder(new EmptyBorder(margin), new EmptyBorder(padding)));
		}

		@Override
		protected void paintComponent(Graphics g) {
			Graphics2D g2d = (Graphics2D) g;

			g2d.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);

			RoundRectangle2D shape = new RoundRectangle2D.Float(margin.left, margin.top + 1, getWidth() - (margin.left + margin.right), getHeight() - 2, arc, arc);

			g2d.setComposite(AlphaComposite.SrcOver.derive(alpha));

			// accent tinted pill (theme aware)
			g2d.setPaint(UIManager.getColor("App.sidebar.selectionBackground"));
			g2d.fill(shape);

			g2d.setFont(getFont());
			g2d.setPaint(UIManager.getColor("App.sidebar.selectionForeground"));

			Rectangle2D textBounds = g2d.getFontMetrics().getStringBounds(getText(), g2d);
			g2d.drawString(getText(), (float) (shape.getCenterX() - textBounds.getX() - (textBounds.getWidth() / 2f)), (float) (shape.getCenterY() - textBounds.getY() - (textBounds.getHeight() / 2)));
		}

		public void setAlpha(float alpha) {
			this.alpha = alpha;
		}
	}

}
