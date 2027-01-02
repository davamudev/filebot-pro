package dev.davamu.filebotpro.ui.rename;

import static dev.davamu.filebotpro.Logging.*;
import static dev.davamu.filebotpro.util.ui.SwingUI.*;

import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.net.URI;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.logging.Level;

import javax.swing.Icon;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.SwingConstants;
import javax.swing.SwingWorker;

import com.formdev.flatlaf.util.UIScale;

import dev.davamu.filebotpro.WebServices;
import dev.davamu.filebotpro.web.Datasource;
import dev.davamu.filebotpro.web.Episode;
import dev.davamu.filebotpro.web.EpisodeFormat;
import dev.davamu.filebotpro.web.Movie;
import dev.davamu.filebotpro.web.MovieInfo;
import dev.davamu.filebotpro.web.SearchResult;
import dev.davamu.filebotpro.web.SeriesInfo;
import dev.davamu.filebotpro.web.ThumbnailProvider;
import dev.davamu.filebotpro.web.ThumbnailProvider.ResolutionVariant;
import net.miginfocom.swing.MigLayout;

/**
 * Poster and the main facts of the selected movie or episode, next to its bindings: enough to see at a glance whether the match is the right one. What is already
 * known is shown right away; the poster and the details of a movie are looked up in the background (and cached like any other lookup).
 */
class MatchInfoCard extends JPanel {

	private static final int POSTER_HEIGHT = 168;
	private static final int TEXT_WIDTH = 190;
	private static final int MAX_OVERVIEW = 320;

	private final JLabel poster = new JLabel() {

		@Override
		protected void paintComponent(Graphics g) {
			// all of the poster, also if there is not enough room for its size
			Icon icon = getIcon();
			if (icon == null || icon.getIconHeight() <= getHeight()) {
				super.paintComponent(g);
				return;
			}

			Graphics2D g2 = (Graphics2D) g.create();
			g2.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
			double scale = getHeight() / (double) icon.getIconHeight();
			g2.scale(scale, scale);
			icon.paintIcon(this, g2, 0, 0);
			g2.dispose();
		}
	};
	private final JLabel text = new JLabel();

	// posters of the movies and series seen in this session, so that moving through the episodes of a series does not flicker
	private final Map<String, Icon> posters = new LinkedHashMap<String, Icon>(16, 0.75f, true) {

		@Override
		protected boolean removeEldestEntry(Map.Entry<String, Icon> eldest) {
			return size() > 50;
		}
	};

	private SwingWorker<Object[], Void> worker;

	public MatchInfoCard() {
		super(new MigLayout("insets 4 4 4 8, fill", "[][grow, fill]", "[top]"));

		// titles and plots are data
		putClientProperty(dev.davamu.filebotpro.ui.i18n.Translator.KEEP, dev.davamu.filebotpro.ui.i18n.Translator.ALL);
		setOpaque(false);

		poster.setVerticalAlignment(SwingConstants.TOP);
		text.setVerticalAlignment(SwingConstants.TOP);

		add(poster, "aligny top, hmin 0, hidemode 3");
		add(text, "aligny top, wmin 0, hmin 0");
		setInfo(null);
	}

	/**
	 * @param info
	 *            matched movie or episode, or anything else to hide the card
	 */
	public void setInfo(Object info) {
		if (worker != null) {
			worker.cancel(true);
			worker = null;
		}

		if (!(info instanceof Movie) && !(info instanceof Episode)) {
			setVisible(false);
			return;
		}

		setVisible(true);
		text.setText(html(getLines(info, null), null));
		text.setToolTipText(null);

		String key = getPosterKey(info);
		Icon icon = posters.get(key);
		poster.setIcon(icon);
		poster.setVisible(icon != null);

		ResolutionVariant variant = getGraphicsConfiguration() == null ? ResolutionVariant.NORMAL : ResolutionVariant.fromScaleFactor(this);

		worker = new SwingWorker<Object[], Void>() {

			@Override
			protected Object[] doInBackground() throws Exception {
				Icon image = icon;
				MovieInfo details = null;

				try {
					if (image == null) {
						image = fetchPoster(info, variant);
					}
				} catch (Exception e) {
					debug.log(Level.FINE, e, e::toString);
				}

				try {
					if (info instanceof Movie && !isCancelled()) {
						Movie movie = (Movie) info;
						details = WebServices.TheMovieDB.getMovieInfo(movie, movie.getLanguage(), false);
					}
				} catch (Exception e) {
					debug.log(Level.FINE, e, e::toString);
				}

				return new Object[] { image, details };
			}

			@Override
			protected void done() {
				if (isCancelled() || worker != this) {
					return;
				}

				try {
					Object[] result = get();
					if (result[0] != null) {
						posters.put(key, (Icon) result[0]);
						poster.setIcon((Icon) result[0]);
						poster.setVisible(true);
					}
					if (result[1] != null) {
						MovieInfo details = (MovieInfo) result[1];
						text.setText(html(getLines(info, details), details.getOverview()));
						text.setToolTipText(details.getOverview() == null || details.getOverview().isEmpty() ? null : "<html><body style='width:" + UIScale.scale(360) + "px'>" + escapeHTML(details.getOverview()) + "</body></html>");
					}
				} catch (Exception e) {
					debug.log(Level.FINE, e, e::toString);
				}
			}
		};
		worker.execute();
	}

	private static String getPosterKey(Object info) {
		if (info instanceof Movie) {
			Movie movie = (Movie) info;
			return "movie:" + movie.getTmdbId() + ":" + movie.getImdbId();
		}

		SeriesInfo series = ((Episode) info).getSeriesInfo();
		return series == null ? "series:" + ((Episode) info).getSeriesName() : series.getDatabase() + ":" + series.getId();
	}

	private static Icon fetchPoster(Object info, ResolutionVariant variant) throws Exception {
		Datasource service;
		SearchResult key;

		if (info instanceof Movie) {
			service = WebServices.TheMovieDB;
			key = (Movie) info;
		} else {
			SeriesInfo series = ((Episode) info).getSeriesInfo();
			if (series == null || series.getId() == null || series.getDatabase() == null) {
				return null;
			}
			service = WebServices.getEpisodeListProvider(series.getDatabase());
			key = new SearchResult(series.getId(), series.getName());
		}

		if (!(service instanceof ThumbnailProvider)) {
			return null;
		}

		// the larger image of the two that the databases offer, since the poster is larger than the thumbnails of the selection dialogs
		URI image = ((ThumbnailProvider) service).getPoster(key, ResolutionVariant.RETINA);
		return dev.davamu.filebotpro.ThumbnailServices.getPoster(image, POSTER_HEIGHT, variant);
	}

	/**
	 * Title first, then one line per kind of fact (only the facts that are known)
	 */
	static List<String> getLines(Object info, MovieInfo details) {
		List<String> lines = new ArrayList<String>();

		if (info instanceof Movie) {
			Movie movie = (Movie) info;
			lines.add(movie.getYear() > 0 ? movie.getName() + " (" + movie.getYear() + ")" : movie.getName());

			if (details != null) {
				lines.add(join(" · ", details.getRuntime() == null || details.getRuntime() <= 0 ? null : details.getRuntime() + " min", details.getCertification(), details.getRating() == null || details.getRating() <= 0 ? null : String.format("★ %.1f", details.getRating())));
				lines.add(details.getGenres() == null ? null : join(", ", details.getGenres().stream().limit(3).toArray()));
			}
			lines.add(join(" · ", movie.getTmdbId() > 0 ? "TheMovieDB " + movie.getTmdbId() : null, movie.getImdbId() > 0 ? String.format("IMDb tt%07d", movie.getImdbId()) : null));
		} else {
			Episode episode = (Episode) info;
			SeriesInfo series = episode.getSeriesInfo();

			lines.add(episode.getSeriesName());
			lines.add(join(" · ", EpisodeFormat.SeasonEpisode.formatSxE(episode), episode.getTitle()));
			lines.add(join(" · ", episode.getAirdate(), episode.getRuntime() == null || episode.getRuntime() <= 0 ? null : episode.getRuntime() + " min"));

			if (series != null) {
				lines.add(join(" · ", series.getNetwork(), series.getCertification(), series.getRating() == null || series.getRating() <= 0 ? null : String.format("★ %.1f", series.getRating())));
				lines.add(series.getGenres() == null ? null : join(", ", series.getGenres().stream().limit(3).toArray()));
				lines.add(join(" ", series.getDatabase(), series.getId()));
			}
		}

		lines.removeIf(line -> line == null || line.isEmpty());
		return lines;
	}

	private static String join(String separator, Object... values) {
		StringBuilder text = new StringBuilder();
		for (Object value : values) {
			if (value != null && !value.toString().isEmpty()) {
				text.append(text.length() > 0 ? separator : "").append(value);
			}
		}
		return text.toString();
	}

	private static String html(List<String> lines, String overview) {
		StringBuilder html = new StringBuilder("<html><body style='width:").append(UIScale.scale(TEXT_WIDTH)).append("px'>");
		for (int i = 0; i < lines.size(); i++) {
			html.append(i == 0 ? "<b>" : "<br>").append(escapeHTML(lines.get(i))).append(i == 0 ? "</b>" : "");
		}
		if (overview != null && !overview.isEmpty()) {
			String summary = overview.length() <= MAX_OVERVIEW ? overview : overview.substring(0, MAX_OVERVIEW).trim() + "…";
			html.append("<br><br>").append(escapeHTML(summary));
		}
		return html.append("</body></html>").toString();
	}

}
