package dev.outercraft.client.compat.sodium;

/** A section manager's copies of sections of the world, which it builds what is drawn from. */
public interface SectionCopies {
	/** A section has changed: what copy there is of it is not to be used any more. */
	void outercraft$forget(long node);
}
