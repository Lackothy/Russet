// Modified for Russet: floating ground (LmIn.floating, the End): a column's ground ends at its solid run's bottom, and a cell
// may hold nothing; a wet cell's skirt is the water's body (LM_K_WATER).
// Far terrain as meshes (mcopt.metal.lod, -Dmcopt.lod.render=mesh): the clipmap's block columns (LodClip's words) turned into
// quads, one tile (64 x 64 cells of one level) at a time. Shared by the game's native library (mclod.m, called from the far
// terrain's workers) and an offline test harness, so both draw the same quads.
//
// A cell is a set of solid y-intervals: the column under its top (a crown cell: the ground under its crown, then the crown's
// runs of leaves floating over it). Faces are what one cell's intervals show where its neighbor's don't: tops, the undersides
// of floating runs, walls toward each neighbor. Coplanar faces of the same kind merge greedily inside a block of B x B cells.
// The fragment stage looks every pixel's colors, textures and occlusion up in the clipmap by position, so merging is purely
// geometric.
//
// Per block the quads come in groups, so the GPU's per-frame cull can drop whole groups that face away or aren't needed:
//   0 tops, 1 undersides, 2-5 walls inside the block (+x, -x, +z, -z), 6-9 walls on its border toward the neighbor cells
//   (exact: down to the neighbor's surface; drawn when the neighbor block is drawn at the same level), 10-13 skirts on its
//   border (down to y -512: drawn when the neighbor block is not, a coarser or finer level's, or the real terrain's), 14 plants
//   (level 0: the crossed quads of grass and flowers), 15 the block's y range.
#ifndef LODMESH_H
#define LODMESH_H

#include <stdint.h>

#define LM_TILE 64
#define LM_GROUPS 16
#define LM_HDR 32
#define LM_DEEP (-512)

enum {
	LM_G_TOP = 0, LM_G_BOTTOM = 1, LM_G_XP = 2, LM_G_XN = 3, LM_G_ZP = 4, LM_G_ZN = 5,
	LM_G_BXP = 6, LM_G_BXN = 7, LM_G_BZP = 8, LM_G_BZN = 9, LM_G_SXP = 10, LM_G_SXN = 11, LM_G_SZP = 12, LM_G_SZN = 13,
	LM_G_PLANT = 14, LM_G_INFO = 15
};

enum { LM_F_TOP = 0, LM_F_XP = 1, LM_F_XN = 2, LM_F_ZP = 3, LM_F_ZN = 4, LM_F_BOTTOM = 5, LM_F_PLANT = 6 };
// What a face is of: the ground (or the whole column), a crown's leaves, the ground under a crown.
// Russet: and a wet cell's skirt, drawn as the water's body (columns.metal: the kind of the fill under the real water).
enum { LM_K_GROUND = 0, LM_K_CROWN = 1, LM_K_UNDER = 2, LM_K_WATER = 3 };

typedef struct {
	const uint32_t *geom;
	const uint32_t *crown;
	const uint32_t *runs;
	const uint32_t *plantA;
	const uint32_t *plantB;
	int logN;
	int level;
	int tx, tz;
	int neighbors;
	int block;                // cells per block side: 8 or 16
	// Russet: the End's floating islands. A column's ground reaches down only as deep as its top solid run (the geometry word's
	// bits 25-31; 0 all the way), so its underside and the walls under its neighbors' bottoms are faces too, and a cell whose
	// top is at LM_DEEP holds nothing (the void). No cell is an occluder (the horizon cull's parts): the void shows under
	// every island.
	int floating;
} LmIn;

int lm_mesh(const LmIn *in, uint32_t *header, uint32_t *quads, int cap);

#endif
