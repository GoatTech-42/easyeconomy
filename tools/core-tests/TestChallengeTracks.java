import dev.easyeconomy.challenge.ChallengeConfig.Challenge;
import dev.easyeconomy.challenge.ChallengeTrack;
import java.util.List;

public final class TestChallengeTracks {
	private static void check(boolean expected) { if (!expected) throw new AssertionError(); }
	private static Challenge at(String dimension) { var c = new Challenge(); c.dimension = dimension; return c; }
	public static void main(String[] args) {
		var base = at(null);
		var home = at("minecraft:overworld");
		var nether = at("minecraft:the_nether");
		var end = at("minecraft:the_end");
		var custom = at("someone:moon");
		var all = List.of(custom, nether, base, end, home);
		check(ChallengeTrack.visible(List.of(base, home)).equals(List.of(ChallengeTrack.ALL)));
		check(ChallengeTrack.visible(all).equals(List.of(ChallengeTrack.values())));
		check(ChallengeTrack.ALL.filter(all).equals(all));
		check(ChallengeTrack.OVERWORLD.filter(all).equals(List.of(base, home)));
		check(ChallengeTrack.NETHER.filter(all).equals(List.of(nether)));
		check(ChallengeTrack.END.filter(all).equals(List.of(end)));
		System.out.println("ChallengeTracks PASS");
	}
}
