package dev.easyeconomy.economy;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;

/** Ranked snapshot of wallet balances. Iteration order never decides ties. */
public final class BalanceBoard {
	private BalanceBoard() { }
	public record Row(UUID id, String name, long balance, int rank) { }
	private record Entry(UUID id, String name, long balance) { }
	public static List<Row> rank(Map<UUID, Long> balances, Function<UUID, String> name) {
		var entries = new ArrayList<Entry>();
		balances.forEach((id, balance) -> {
			String label = name.apply(id);
			entries.add(new Entry(id, label == null || label.isBlank() ? "Unknown player" : label, balance));
		});
		entries.sort(Comparator.comparingLong(Entry::balance).reversed().thenComparing(Entry::name, String.CASE_INSENSITIVE_ORDER)
				.thenComparing(Entry::id));
		var rows = new ArrayList<Row>(entries.size());
		int rank = 0;
		long prior = Long.MIN_VALUE;
		for (var e : entries) {
			if (rows.isEmpty() || e.balance != prior) rank = rows.size() + 1;
			rows.add(new Row(e.id, e.name, e.balance, rank));
			prior = e.balance;
		}
		return List.copyOf(rows);
	}
}
