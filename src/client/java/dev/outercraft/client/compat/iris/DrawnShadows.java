package dev.outercraft.client.compat.iris;

import org.joml.Matrix4f;
import org.joml.Vector3d;

import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.client.round.RoundThings;
import dev.outercraft.client.round.RoundView;

/**
 * Which creatures and the like can shade something in the picture, on a planet drawn as a ball: Iris's own test (one of several, each a kind of
 * the game's view test), asked of where they are drawn.
 */
public final class DrawnShadows extends Frustum {
	private final Frustum usual;

	public DrawnShadows(Frustum usual) {
		super(new Matrix4f(), new Matrix4f());
		this.usual = usual;
	}

	@Override
	public boolean isVisible(AABB box) {
		Vec3 middle = box.getCenter();
		RoundView round = RoundThings.here();
		Vector3d at = round == null ? null : RoundThings.drawn(middle.x, middle.y, middle.z);
		return usual.isVisible(at == null ? box : around(round.camera(), at, Math.sqrt(box.getXsize() * box.getXsize() + box.getYsize() * box.getYsize() + box.getZsize() * box.getZsize()) / 2));
	}

	/** The box so far out round a place from the camera. */
	public static AABB around(Vec3 camera, Vector3d at, double out) {
		return AABB.ofSize(camera.add(at.x, at.y, at.z), 2 * out, 2 * out, 2 * out);
	}
}
