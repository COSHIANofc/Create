package com.simibubi.create.foundation.render;

/**
 * Conservative workaround for the reported HD 4600 rendering corruption
 * (Fabricators-of-Create/Create#1927). Not a general Intel GPU blacklist.
 */
public final class LegacyIntelFlywheelCompatibility {
	private LegacyIntelFlywheelCompatibility() {}

	public static boolean useFallback(String os, String renderer, String version, boolean allowAccelerated) {
		return !allowAccelerated && os != null && os.startsWith("Windows")
			&& "Intel(R) HD Graphics 4600".equals(renderer)
			&& "3.2.0 - Build 20.19.15.4835".equals(version);
	}
}
