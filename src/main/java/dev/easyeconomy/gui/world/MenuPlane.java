package dev.easyeconomy.gui.world;

import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

/** Shared projection for rendering and picking. Canvas coordinates start at the upper left. */
public record MenuPlane(Vec3 eye, Vec3 forward, Vec3 right, Vec3 up, float yaw, float pitch) {
	public static final int WIDTH = 1040;
	public static final int HEIGHT = 588;
	private static final double DISTANCE = 1.25;
	public static final double UNIT = 0.00243;
	// raised a little so the first-person hand stays off the window
	private static final int LIFT = 39;

	// Always upright: looking up or down when opening must not tilt the window.
	public static MenuPlane capture(Vec3 eye, float yaw, float unused) {
		float pitch = 0;
		// Entity spawn packets use one byte for yaw. Place every layer on
		// the same angle the client will actually render, to keep the full
		// backplate behind the smaller controls at every opening direction.
		yaw = Mth.unpackDegrees(Mth.packDegrees(Mth.wrapDegrees(yaw) + 180.0f / 256));
		Vec3 forward = Vec3.directionFromRotation(pitch, yaw);
		Vec3 right = Vec3.directionFromRotation(0, yaw).cross(new Vec3(0, 1, 0)).normalize();
		return new MenuPlane(eye, forward, right, right.cross(forward).normalize(), yaw, pitch);
	}

	public Vec3 point(double x, double y, double depth) {
		double k = shrink(depth);
		return eye.add(forward.scale(DISTANCE - depth))
				.add(right.scale((x - WIDTH / 2.0) * UNIT * k))
				.add(up.scale((HEIGHT / 2.0 - y + LIFT) * UNIT * k));
	}

	/**
	 * Layers float slightly in front of the window. Shrinking their offsets and
	 * sizes by their distance keeps each one exactly over its spot as seen from
	 * the eye that opened the menu.
	 */
	public static double shrink(double depth) {
		return (DISTANCE - depth) / DISTANCE;
	}

	public boolean inFront(Vec3 viewer) {
		return distanceFrom(viewer) > .40;
	}

	private double distanceFrom(Vec3 viewer) {
		return DISTANCE - viewer.subtract(eye).dot(forward);
	}

	public Cursor pick(Vec3 viewer, float yaw, float pitch) {
		Vec3 ray = Vec3.directionFromRotation(pitch, yaw);
		double cosine = ray.dot(forward);
		double distance = distanceFrom(viewer);
		if (cosine < 0.05 || distance <= .40) return null;
		Vec3 offset = viewer.subtract(eye).add(ray.scale(distance / cosine));
		return new Cursor(WIDTH / 2.0 + offset.dot(right) / UNIT,
				HEIGHT / 2.0 + LIFT - offset.dot(up) / UNIT);
	}

	public record Cursor(double x, double y) {
		public boolean inside(int left, int top, int width, int height) {
			return x >= left && x < left + width && y >= top && y < top + height;
		}
	}
}
