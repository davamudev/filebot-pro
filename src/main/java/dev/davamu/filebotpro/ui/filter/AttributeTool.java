package dev.davamu.filebotpro.ui.filter;

import static java.util.stream.Collectors.*;
import static javax.swing.BorderFactory.*;
import static dev.davamu.filebotpro.Logging.*;
import static dev.davamu.filebotpro.MediaTypes.*;
import static dev.davamu.filebotpro.media.XattrMetaInfo.*;
import static dev.davamu.filebotpro.ui.PostProcessFeatures.*;
import static dev.davamu.filebotpro.ui.ThemeSupport.*;
import static dev.davamu.filebotpro.util.FileUtilities.*;
import static dev.davamu.filebotpro.util.ui.SwingUI.*;

import java.io.File;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.logging.Level;
import java.util.stream.IntStream;

import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.ListSelectionModel;
import javax.swing.table.AbstractTableModel;
import javax.swing.table.TableModel;

import com.formdev.flatlaf.util.UIScale;

import dev.davamu.filebotpro.ResourceManager;
import dev.davamu.filebotpro.cli.PostProcess;
import dev.davamu.filebotpro.cli.PostProcess.Feature;
import dev.davamu.filebotpro.ui.Accessibility;
import dev.davamu.filebotpro.util.ui.LoadingOverlayPane;
import dev.davamu.filebotpro.util.ui.ProgressMonitor;
import dev.davamu.filebotpro.util.ui.WrapLayout;
import dev.davamu.filebotpro.web.Episode;
import dev.davamu.filebotpro.web.Movie;
import dev.davamu.filebotpro.web.SeriesInfo;
import net.miginfocom.swing.MigLayout;

class AttributeTool extends Tool<TableModel> {

	private JTable table = new JTable(new FileAttributesTableModel());

	public AttributeTool() {
		super("Attributes");

		Accessibility.name(table, "Stored attributes");
		table.setAutoCreateRowSorter(true);
		table.setAutoCreateColumnsFromModel(true);
		table.setFillsViewportHeight(true);

		table.setAutoResizeMode(JTable.AUTO_RESIZE_SUBSEQUENT_COLUMNS);
		table.setSelectionMode(ListSelectionModel.MULTIPLE_INTERVAL_SELECTION);

		table.setBackground(getPanelBackground());
		table.setGridColor(getColor(0xEEEEEE));
		table.setRowHeight(UIScale.scale(25));

		JScrollPane scrollPane = new JScrollPane(table);
		scrollPane.setBorder(createEmptyBorder());

		// post-processing features for the selected files (or all files)
		JPanel toolbar = new JPanel(new MigLayout("insets 8 8 8 8, fill", "[pref!]0[grow, fill]4[pref!]", "[center]"));
		toolbar.setOpaque(false);
		toolbar.add(new JLabel("Apply:"));

		// in as many rows as the window needs
		JPanel options = WrapLayout.createPanel(12, 6);
		options.setOpaque(false);
		for (Feature feature : getAttributeFeatures()) {
			JCheckBox checkbox = new JCheckBox(getFeatureLabel(feature), feature == Feature.artwork || feature == Feature.nfo);
			checkbox.setToolTipText(getFeatureDescription(feature));
			checkbox.addActionListener(evt -> {
				if (checkbox.isSelected()) {
					setUp(this, feature);
				}
			});
			features.put(feature, checkbox);
			options.add(checkbox);
		}
		toolbar.add(options);
		toolbar.add(applyButton);

		setLayout(new MigLayout("insets 0, gap 0, fill, flowy", "[grow, fill]", "[pref!][grow, fill]"));
		add(toolbar);
		add(new LoadingOverlayPane(scrollPane, this), "grow");
	}

	private final Map<Feature, JCheckBox> features = new EnumMap<Feature, JCheckBox>(Feature.class);

	private final JButton applyButton = newButton("Apply", ResourceManager.getIcon("action.attributes"), evt -> apply());

	private void apply() {
		Set<Feature> selection = features.entrySet().stream().filter(it -> it.getValue().isSelected()).map(Map.Entry::getKey).collect(toCollection(() -> EnumSet.noneOf(Feature.class)));
		List<File> files = getSelectedFiles();

		if (selection.isEmpty() || files.isEmpty()) {
			log.info("Select the features to apply and load files that have been renamed before");
			return;
		}

		// modal progress dialog with cancel (artwork downloads and tagging may take a while)
		try {
			ProgressMonitor.runTask("Apply", String.format("Apply %s to %d files", selection, files.size()), (message, progress, cancelled) -> {
				PostProcess.apply(files, selection, message, progress, cancelled);
				return null;
			}).get();
			log.info(String.format("Applied %s to %d files", selection, files.size()));
		} catch (CancellationException e) {
			log.info("Cancelled");
		} catch (Exception e) {
			log.log(Level.WARNING, e, e::toString);
		}
	}

	private List<File> getSelectedFiles() {
		TableModel model = table.getModel();
		int[] rows = table.getSelectedRows().length > 0 ? table.getSelectedRows() : IntStream.range(0, table.getRowCount()).toArray();
		return IntStream.of(rows).map(table::convertRowIndexToModel).mapToObj(i -> (File) model.getValueAt(i, 3)).collect(toList());
	}

	@Override
	protected TableModel createModelInBackground(List<File> root) {
		FileAttributesTableModel model = new FileAttributesTableModel();

		if (root.isEmpty()) {
			return model;
		}

		List<File> files = listFiles(root, filter(VIDEO_FILES, SUBTITLE_FILES), HUMAN_NAME_ORDER);

		for (File file : files) {
			Object metaObject = xattr.getMetaInfo(file);
			String originalName = xattr.getOriginalName(file);

			if (metaObject instanceof Episode) {
				SeriesInfo seriesInfo = ((Episode) metaObject).getSeriesInfo();
				if (seriesInfo != null) {
					model.addRow(String.format("%s::%d", seriesInfo.getDatabase(), seriesInfo.getId()), metaObject, originalName, file);
				}
			} else if (metaObject instanceof Movie) {
				Movie movie = (Movie) metaObject;
				if (movie.getTmdbId() > 0) {
					model.addRow(String.format("%s::%d", "TheMovieDB", movie.getTmdbId()), metaObject, originalName, file);
				} else if (movie.getImdbId() > 0) {
					model.addRow(String.format("%s::%d", "OMDb", movie.getImdbId()), metaObject, originalName, file);
				}
			}

			if (Thread.interrupted()) {
				throw new CancellationException();
			}
		}

		return model;
	}

	@Override
	protected void setModel(TableModel model) {
		table.setModel(model);
	}

	private static class FileAttributesTableModel extends AbstractTableModel {

		private final List<Object[]> rows = new ArrayList<Object[]>();

		public boolean addRow(Object... row) {
			if (row.length != getColumnCount())
				return false;

			return rows.add(row);
		}

		@Override
		public int getColumnCount() {
			return 4;
		}

		@Override
		public String getColumnName(int column) {
			switch (column) {
			case 0:
				return "Meta ID";
			case 1:
				return "Meta Attributes";
			case 2:
				return "Original Name";
			case 3:
				return "File Path";
			}
			return null;
		}

		@Override
		public int getRowCount() {
			return rows.size();
		}

		@Override
		public Object getValueAt(int rowIndex, int columnIndex) {
			return rows.get(rowIndex)[columnIndex];
		}

	}

}
