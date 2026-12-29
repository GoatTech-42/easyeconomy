package dev.easyeconomy.challenge;

import java.util.ArrayList;
import java.util.List;

/** Browse related challenges without making portal access an economy rule. */
public enum ChallengeTrack {
	ALL("All", "", 19),
	OVERWORLD("Overworld", "minecraft:overworld", 20),
	NETHER("Nether", "minecraft:the_nether", 24),
	END("End", "minecraft:the_end", 25);

	public final String title;
	public final String dimension;
	public final int slot;
	ChallengeTrack(String title, String dimension, int slot) {
		this.title = title;
		this.dimension = dimension;
		this.slot = slot;
	}

	public boolean includes(ChallengeConfig.Challenge challenge) {
		return this == ALL || dimension.equals(challenge.dimension)
				|| this == OVERWORLD && (challenge.dimension == null || challenge.dimension.isBlank());
	}

	public List<ChallengeConfig.Challenge> filter(List<ChallengeConfig.Challenge> challenges) {
		return this == ALL ? challenges : challenges.stream().filter(this::includes).toList();
	}

	public static List<ChallengeTrack> visible(List<ChallengeConfig.Challenge> challenges) {
		var result = new ArrayList<ChallengeTrack>();
		result.add(ALL);
		for (ChallengeTrack track : List.of(OVERWORLD, NETHER, END)) {
			if (challenges.stream().anyMatch(track::includes)) result.add(track);
		}
		// The default catalog and ungrouped custom configs retain one simple list.
		return result.size() > 2 ? List.copyOf(result) : List.of(ALL);
	}
}
