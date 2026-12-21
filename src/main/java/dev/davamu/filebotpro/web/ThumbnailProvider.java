package dev.davamu.filebotpro.web;

import java.awt.Component;
import java.net.URI;
import java.util.List;
import java.util.Map;

import javax.swing.Icon;

public interface ThumbnailProvider {

	Map<SearchResult, Icon> getThumbnails(List<SearchResult> keys, ResolutionVariant variant) throws Exception;

	/**
	 * @return address of the poster of a movie or series, or null if it has none
	 */
	URI getPoster(SearchResult key, ResolutionVariant variant);

	public static enum ResolutionVariant {

		NORMAL(1), RETINA(2);

		public final int scaleFactor;

		private ResolutionVariant(int scaleFactor) {
			this.scaleFactor = scaleFactor;
		}

		public static ResolutionVariant fromScaleFactor(Component parent) {
			return parent.getGraphicsConfiguration().getDefaultTransform().getScaleX() > 1 ? ResolutionVariant.RETINA : ResolutionVariant.NORMAL;
		}
	}

}
