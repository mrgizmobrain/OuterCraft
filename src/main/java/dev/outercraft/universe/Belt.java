package dev.outercraft.universe;

/**
 * An asteroid belt: a ring of clusters of rock ({@link OrbitingPlot}s) round a star, in one to three
 * circular lanes in the system's plane.
 *
 * @param name what it is called; its clusters are called after it
 * @param parent index of the star it goes round
 * @param radius distance of its middle lane from the star, in blocks
 * @param halfWidth how far its outermost clusters' reach goes either side of the middle lane
 * @param lanes how many lanes of clusters it has
 * @param seed for anything drawn from it alone, such as the specks seen from afar
 */
public record Belt(String name, int parent, double radius, double halfWidth, int lanes, long seed) {
}
