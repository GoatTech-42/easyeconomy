import dev.easyeconomy.economy.BalanceBoard;
import java.util.*;

public class TestBalanceBoard {
	private static void check(boolean ok, String note) { if (!ok) throw new AssertionError(note); }
	public static void main(String[] args) {
		UUID a = new UUID(0, 1), b = new UUID(0, 2), c = new UUID(0, 3), d = new UUID(0, 4);
		var balances = new LinkedHashMap<UUID, Long>();
		balances.put(d, 0L);
		balances.put(c, 10L);
		balances.put(b, 20L);
		balances.put(a, 20L);
		Map<UUID, String> names = Map.of(a, "Kari", b, "kari", c, "Bex");
		var rows = BalanceBoard.rank(balances, names::get);
		check(rows.stream().map(BalanceBoard.Row::id).toList().equals(List.of(a, b, c, d)), "balance then name and UUID");
		check(rows.stream().map(BalanceBoard.Row::rank).toList().equals(List.of(1, 1, 3, 4)), "competition ranks");
		check(rows.getLast().name().equals("Unknown player"), "offline fallback");
		check(BalanceBoard.rank(Map.of(), id -> "").isEmpty(), "empty");
		check(BalanceBoard.rank(Map.of(a, Long.MIN_VALUE), id -> "").getFirst().rank() == 1, "long boundary");
		System.out.println("BalanceBoard PASS");
	}
}
