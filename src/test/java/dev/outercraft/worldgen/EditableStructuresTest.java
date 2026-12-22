package dev.outercraft.worldgen;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import net.minecraft.core.BlockPos;

import dev.outercraft.worldgen.alien.AlienBlueprints.Blueprint;

/** OuterCraft's own structures, laid out for editing with structure blocks (2026-12-21). */
class EditableStructuresTest {
	@BeforeAll
	static void bootstrap() {
		SharedConstants.tryDetectVersion();
		Bootstrap.bootStrap();
	}

	/** Each fits a structure block's box (48 a side at most), and holds every block its coded form has; with no server, it is as coded. */
	@Test
	void eachFitsAStructureBlocksBoxAndHoldsItsBlocks() {
		for (EditableStructures.Kind kind : EditableStructures.Kind.values()) {
			int[] box = kind.bounds();

			for (int axis = 0; axis < 3; axis++) {
				int size = box[axis + 3] - box[axis] + 1;
				assertTrue(size > 0 && size <= 48, kind + " is " + size + " along axis " + axis);
			}

			for (long seed = 0; seed < 5; seed++) {
				Blueprint coded = kind.coded(seed);
				assertFalse(coded.blocks.isEmpty());

				for (BlockPos pos : coded.blocks.keySet()) {
					assertTrue(pos.getX() >= box[0] && pos.getY() >= box[1] && pos.getZ() >= box[2] && pos.getX() <= box[3] && pos.getY() <= box[4]
							&& pos.getZ() <= box[5], kind + " seed " + seed + ": " + pos + " outside its box");
				}
			}

			assertEquals(kind.coded(3).blocks, EditableStructures.blueprint(kind, 3).blocks, "not edited, it is as coded");
		}
	}
}
