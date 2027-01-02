package com.simibubi.create.foundation.mixin.compat.flywheel;

import org.slf4j.LoggerFactory;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.simibubi.create.foundation.render.LegacyIntelFlywheelCompatibility;

import dev.engine_room.flywheel.backend.gl.GlCompat;

/**
 * Uses Flywheel's own unsupported-backend fallback, without rewriting its config.
 * Both accelerated backends are disabled only for the reported driver signature.
 */
@Mixin(value = GlCompat.class, remap = false)
public abstract class FlywheelGlCompatMixin {
	@Shadow @Final public static String GL_RENDERER_STRING;
	@Shadow @Final public static String GL_VERSION_STRING;
	@Unique private static boolean create$legacyIntelWarningLogged;

	@Inject(method = {"isInstancingSupported", "isIndirectSupported"}, at = @At("RETURN"), cancellable = true, remap = false)
	private static void create$guardLegacyIntel(CallbackInfoReturnable<Boolean> cir) {
		if (!cir.getReturnValueZ())
			return;
		if (!LegacyIntelFlywheelCompatibility.useFallback(System.getProperty("os.name"),
			GL_RENDERER_STRING, GL_VERSION_STRING, Boolean.getBoolean("create.allowLegacyIntelFlywheel")))
			return;

		if (!create$legacyIntelWarningLogged) {
			create$legacyIntelWarningLogged = true;
			LoggerFactory.getLogger("Create").warn("Disabling an accelerated Flywheel backend for Intel HD Graphics 4600 "
				+ "driver 20.19.15.4835 (Create issue #1927); use -Dcreate.allowLegacyIntelFlywheel=true "
				+ "to opt out for testing.");
		}
		cir.setReturnValue(false);
	}
}
