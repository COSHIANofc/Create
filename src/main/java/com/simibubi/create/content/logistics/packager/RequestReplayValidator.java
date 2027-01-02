package com.simibubi.create.content.logistics.packager;

import java.util.List;
import java.util.Objects;

import net.fabricmc.fabric.api.transfer.v1.storage.Storage;
import net.fabricmc.fabric.api.transfer.v1.storage.StorageView;
import net.fabricmc.fabric.api.transfer.v1.transaction.Transaction;
import net.fabricmc.fabric.api.transfer.v1.transaction.TransactionContext;

/** Experimental: validate original provider paths in actual dispatch order. Never commit. */
public final class RequestReplayValidator {
	private RequestReplayValidator() {}

	public record Reservation<T>(Storage<T> provider, T resource, long amount) {
		public Reservation {
			Objects.requireNonNull(provider);
			Objects.requireNonNull(resource);
			if (amount <= 0) throw new IllegalArgumentException("Reservation must be positive");
		}
	}

	/** Caller must resolve providers before calling and preserve actual dispatch order. */
	public static <T> boolean canReplay(List<Reservation<T>> reservations) {
		if (reservations.isEmpty()) return true;
		if (Transaction.isOpen()) return false;
		try (Transaction tx = Transaction.openOuter()) {
			for (Reservation<T> r : reservations) {
				if (!extractExactly(r, tx)) return false;
			}
			return true;
		}
	}

	private static <T> boolean extractExactly(Reservation<T> request, TransactionContext tx) {
		long remaining = request.amount();
		// Preserve the provider's actual views and filters, never extract from underlyingView.
		for (StorageView<T> view : request.provider().nonEmptyViews()) {
			if (!request.resource().equals(view.getResource())) continue;
			long extracted = view.extract(request.resource(), remaining, tx);
			if (extracted < 0 || extracted > remaining) return false;
			remaining -= extracted;
			if (remaining == 0) return true;
		}
		return false;
	}
}
