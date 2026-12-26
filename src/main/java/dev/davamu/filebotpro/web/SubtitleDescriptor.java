
package dev.davamu.filebotpro.web;


import java.nio.ByteBuffer;

import dev.davamu.filebotpro.vfs.FileInfo;


public interface SubtitleDescriptor extends FileInfo {

	@Override
	String getName();


	String getLanguageName();


	@Override
	String getType();


	ByteBuffer fetch() throws Exception;


	/**
	 * @return true if it only translates the parts in a foreign language
	 */
	default boolean isForced() {
		return false;
	}


	/**
	 * @return true if it also describes the sounds
	 */
	default boolean isHearingImpaired() {
		return false;
	}

}
