package dev.easyeconomy.gui.world;

import com.mojang.math.Transformation;
import org.joml.Matrix4f;
import org.joml.Vector3f;

import java.util.List;

/**
 * The window as one connected sheet: a triangle mesh whose corners were baked
 * from a cloth simulation of the sheet being wadded up. Positions are design
 * units from the window's middle: x right, y up, z towards the viewer.
 */
final class Paper {
	/** Greys per corner; 1 is the flat window colour. */
	static final int SHADES = 6;
	private static final Transformation[][] PIECES;
	private static final String[][] LOOKS;
	private static final int[][] TRIANGLES;
	private static final Vector3f[][] FRAMES;
	/** Frames of the simulation; the ones after it drop the wad away. */
	static final int WAD;
	static final int END;
	private static final Vector3f LIGHT;
	static final int GLIDE;
	/** Which shape the window opens and closes with: paper, unroll, fold, or none for the plain one. */
	static final String STYLE = System.getProperty("easyeconomy.anim", "fold");
	private static final boolean CRUMPLE;

	static {
		CRUMPLE = !STYLE.equals("unroll") && !STYLE.equals("fold");
		GLIDE = 0;
		LIGHT = new Vector3f(-.45f, .65f, .62f).normalize();
		List<String> lines = WorldAssets.lines("/easyeconomy-" + (CRUMPLE ? "paper" : STYLE) + ".txt");
		String[] head = lines.getFirst().split(" ");
		int corners = Integer.parseInt(head[0]), triangles = Integer.parseInt(head[1]), frames = Integer.parseInt(head[2]);
		TRIANGLES = new int[triangles][3];
		for (int i = 0; i < triangles; i++) {
			String[] bits = lines.get(1 + i).split(" ");
			for (int c = 0; c < 3; c++) TRIANGLES[i][c] = Integer.parseInt(bits[c]);
		}
		FRAMES = new Vector3f[frames][corners];
		for (int f = 0; f < frames; f++) {
			String[] bits = lines.get(1 + triangles + f).split(" ");
			for (int v = 0; v < corners; v++) FRAMES[f][v] = new Vector3f(Float.parseFloat(bits[v * 3]),
					Float.parseFloat(bits[v * 3 + 1]), Float.parseFloat(bits[v * 3 + 2]));
		}
		if (CRUMPLE) soften(corners);
		WAD = frames - 1;
		END = WAD + (CRUMPLE ? 5 : 3);
		// Both are fixed, so work them out once rather than on every player's every tick.
		PIECES = new Transformation[END + 1][triangles];
		LOOKS = new String[END + 1][triangles];
		for (int f = 0; f <= END; f++) {
			Vector3f[] smooth = new Vector3f[corners];
			for (int v = 0; v < corners; v++) smooth[v] = new Vector3f();
			Vector3f[] flat = new Vector3f[triangles];
			for (int t = 0; t < triangles; t++) {
				Vector3f a = corner(t, 0, f);
				flat[t] = corner(t, 1, f).sub(a).cross(corner(t, 2, f).sub(a)).normalize();
				for (int v : TRIANGLES[t]) smooth[v].add(flat[t]);
			}
			for (Vector3f normal : smooth) normal.normalize();
			for (int t = 0; t < triangles; t++) {
				PIECES[f][t] = new Transformation(matrix(t, f));
				// Mostly the corner's shared normal, so creases are soft; a little of the face's own.
				StringBuilder look = new StringBuilder("world/paper_");
				for (int v : TRIANGLES[t]) {
					Vector3f n = new Vector3f(smooth[v]).mul(.74f).add(new Vector3f(flat[t]).mul(.26f)).normalize();
					// Folds and the roll are clean faces, so each takes its own light.
					if (!CRUMPLE) n = new Vector3f(flat[t]);
					double lit = Math.abs(n.dot(LIGHT)) - LIGHT.z;
					look.append(Math.clamp(Math.round(1 + Math.min(1, f / 2.0) * (CRUMPLE ? .8 + lit * 11.5 : 1.1 + lit * 9)), CRUMPLE ? 0 : 1, SHADES - 1) + crease(v, f));
				}
				LOOKS[f][t] = look.toString();
			}
		}
	}

	/** Rounds off the jagged cut edge of the crumpled frames. The flat sheet stays square. */
	private static void soften(int corners) {
		// An edge of only one triangle is on the outside of the sheet.
		java.util.Map<Long, Integer> uses = new java.util.HashMap<>();
		for (int[] t : TRIANGLES) for (int i = 0; i < 3; i++) {
			int a = t[i], b = t[(i + 1) % 3];
			uses.merge((long) Math.min(a, b) * corners + Math.max(a, b), 1, Integer::sum);
		}
		List<List<Integer>> beside = new java.util.ArrayList<>();
		for (int v = 0; v < corners; v++) beside.add(new java.util.ArrayList<>());
		uses.forEach((key, n) -> {
			if (n != 1) return;
			int a = (int) (key / corners), b = (int) (key % corners);
			beside.get(a).add(b);
			beside.get(b).add(a);
		});
		for (int f = 1; f < FRAMES.length; f++) {
			float weight = .5f * Math.min(1, f / 3f);
			for (int pass = 0; pass < 4; pass++) {
				Vector3f[] next = new Vector3f[corners];
				for (int v = 0; v < corners; v++) {
					next[v] = FRAMES[f][v];
					if (beside.get(v).size() != 2) continue;
					Vector3f middle = new Vector3f(FRAMES[f][beside.get(v).get(0)]).add(FRAMES[f][beside.get(v).get(1)]).div(2);
					next[v] = new Vector3f(FRAMES[f][v]).lerp(middle, weight);
				}
				FRAMES[f] = next;
			}
		}
	}

	/** A fold catches light along its ridges and holds shadow in its middle crease. */
	private static int crease(int corner, int frame) {
		if (!STYLE.equals("fold") || frame < 4 || frame > WAD) return 0;
		float x = Math.abs(FRAMES[0][corner].x);
		return Math.abs(x - 260) < 1 ? 1 : x < 1 ? -1 : 0;
	}

	static int count() { return TRIANGLES.length; }

	static Transformation piece(int triangle, int frame) { return PIECES[frame][triangle]; }

	/** Item model for a triangle: one digit of grey for each of its corners. */
	static String look(int triangle, int frame) { return LOOKS[frame][triangle]; }

	private static Vector3f corner(int triangle, int c, int frame) {
		int v = TRIANGLES[triangle][c];
		if (frame <= WAD) return new Vector3f(FRAMES[frame][v]);
		// The wad turns a little, falls and shrinks to nothing.
		float t = (frame - WAD) / (float) (END - WAD);
		Vector3f middle = new Vector3f();
		for (Vector3f point : FRAMES[WAD]) middle.add(point);
		middle.div(FRAMES[WAD].length);
		// The roll and the fold just close down to a point.
		if (!CRUMPLE) return new Vector3f(FRAMES[WAD][v]).sub(middle).mul(1 - .6f * t).add(middle);
		return new Vector3f(FRAMES[WAD][v]).sub(middle).rotateZ(t * 2.2f).rotateX(t * 1.4f)
				.mul(1 - .93f * t).add(middle).add(0, -260 * t * t, 30 * t);
	}

	/** Affine map sending the three given points and their normal onto a triangle's. */
	private static Matrix4f frameOf(Vector3f a, Vector3f b, Vector3f c) {
		Vector3f u = new Vector3f(b).sub(a), v = new Vector3f(c).sub(a), n = new Vector3f(u).cross(v).normalize();
		return new Matrix4f(u.x, u.y, u.z, 0, v.x, v.y, v.z, 0, n.x, n.y, n.z, 0, a.x, a.y, a.z, 1);
	}

	/**
	 * The transform for one unit triangle model, in blocks about the window's
	 * middle. Its corners sit at (.5,-.5), (-.5,-.5) and (.5,.5) in display space.
	 */
	private static Matrix4f matrix(int triangle, int frame) {
		float unit = (float) MenuPlane.UNIT;
		Vector3f a = corner(triangle, 0, frame).mul(unit), b = corner(triangle, 1, frame).mul(unit), c = corner(triangle, 2, frame).mul(unit);
		// Every edge is pushed out by the same small distance, thin triangles included, so no seam shows.
		float ab = a.distance(b), bc = b.distance(c), ca = c.distance(a), round = ab + bc + ca;
		float inside = new Vector3f(b).sub(a).cross(new Vector3f(c).sub(a)).length() / round;
		Vector3f middle = new Vector3f(a).mul(bc).add(new Vector3f(b).mul(ca)).add(new Vector3f(c).mul(ab)).div(round);
		float grow = 1 + Math.min(.5f, (CRUMPLE || frame >= 10 ? 2.2f : .8f) * unit / Math.max(inside, 1e-6f));
		for (Vector3f p : List.of(a, b, c)) p.sub(middle).mul(grow).add(middle);
		Matrix4f model = frameOf(new Vector3f(.5f, -.5f, 0), new Vector3f(-.5f, -.5f, 0), new Vector3f(.5f, .5f, 0));
		return frameOf(a, b, c).mul(model.invert());
	}

	/**
	 * How the sheet under a point of the flat window has moved, about that point
	 * in blocks, so anything printed there can be bent along with it.
	 */
	static Matrix4f under(float x, float y, int frame) {
		int best = 0;
		float margin = -Float.MAX_VALUE;
		for (int t = 0; t < TRIANGLES.length; t++) {
			Vector3f a = FRAMES[0][TRIANGLES[t][0]], b = FRAMES[0][TRIANGLES[t][1]], c = FRAMES[0][TRIANGLES[t][2]];
			float area = (b.x - a.x) * (c.y - a.y) - (c.x - a.x) * (b.y - a.y);
			float wb = ((x - a.x) * (c.y - a.y) - (c.x - a.x) * (y - a.y)) / area;
			float wc = ((b.x - a.x) * (y - a.y) - (x - a.x) * (b.y - a.y)) / area;
			float inside = Math.min(1 - wb - wc, Math.min(wb, wc));
			if (inside > margin) { margin = inside; best = t; }
		}
		float unit = (float) MenuPlane.UNIT;
		Matrix4f flat = frameOf(corner(best, 0, 0).mul(unit), corner(best, 1, 0).mul(unit), corner(best, 2, 0).mul(unit));
		Matrix4f now = frameOf(corner(best, 0, frame).mul(unit), corner(best, 1, frame).mul(unit), corner(best, 2, frame).mul(unit));
		return new Matrix4f().translation(-x * unit, -y * unit, 0).mul(now.mul(flat.invert())).translate(x * unit, y * unit, 0);
	}
}
