// Modified for Russet: follows Shade.INSTALLED and Shade.on() (the shaders can be switched while the game runs) where it read Shade.ENABLED.
/*
 * Copyright 2026 mcopt-shade contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package mcopt.metal.shade;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.block.BlockStateModelSet;
import net.minecraft.client.renderer.block.dispatch.BlockStateModelPart;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.model.geometry.BakedQuad;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.DoublePlantBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;

public final class ShadeFoliage {
	static final int LEAVES = 1, PLANT = 2, DOUBLE_LOWER = 3, DOUBLE_UPPER = 4, VINE = 5, CROP = 6;
	private static final int BYTES = 240, MAX_PUSHERS = 8;
	private static final float LEAVES_AMP = 0.075f, VINE_AMP = 0.035f, PLANT_AMP = 0.2f, CROP_AMP = 0.12f;

	private record Pending(int w, int h, int cell, byte[] classes, int sprites) {}

	private static Pending pending;
	private static boolean haveMap;
	private static int mapW, mapH;
	private static double phase0, phase1, phase2, phase3, gustPhase, leaf0, leaf1, leaf2, leaf3;
	private static final float[] leafNow = new float[4], leafPrev = new float[4];

	public static float[] leafNow() {
		return leafNow;
	}

	public static float[] leafPrev() {
		return leafPrev;
	}
	private static long lastNanos;
	private static final double TAU = Math.PI * 2;

	private ShadeFoliage() {
	}

	record Sprite(String path, int x, int y, int w, int h) {}

	static void atlasUploaded(int atlasW, int atlasH, List<Sprite> sprites) {
		if (!Shade.INSTALLED || atlasW <= 0 || atlasH <= 0) return;
		int min = Integer.MAX_VALUE;
		for (Sprite s : sprites) min = Math.min(min, Math.min(s.w, s.h));
		int cell = Integer.highestOneBit(Math.max(8, min == Integer.MAX_VALUE ? 16 : min));
		while (atlasW / cell > 1024 || atlasH / cell > 1024) cell *= 2;
		int w = Math.max(1, (atlasW + cell - 1) / cell), h = Math.max(1, (atlasH + cell - 1) / cell);
		byte[] map = new byte[w * h];
		int n = 0;
		for (Sprite s : sprites) {
			int k = classOf(s.path);
			if (k == 0) continue;
			n++;
			mark(map, w, h, cell, s.x, s.y, s.w, s.h, k);
		}
		pending = new Pending(w, h, cell, map, n);
	}

	private static void mark(byte[] map, int w, int h, int cell, int sx, int sy, int sw, int sh, int k) {
		for (int ty = Math.max(0, (sy + cell / 2) / cell); ty < h && ty * cell + cell / 2 < sy + sh; ty++)
			for (int tx = Math.max(0, (sx + cell / 2) / cell); tx < w && tx * cell + cell / 2 < sx + sw; tx++) map[ty * w + tx] = (byte) k;
		int cx = Math.min(w - 1, (sx + sw / 2) / cell), cy = Math.min(h - 1, (sy + sh / 2) / cell);
		map[cy * w + cx] = (byte) k;
	}

	private static int classOfBlock(String id, BlockState state) {
		if (isDouble(id)) {
			if (!state.hasProperty(DoublePlantBlock.HALF)) return 0;
			return state.getValue(DoublePlantBlock.HALF) == DoubleBlockHalf.UPPER ? DOUBLE_UPPER : DOUBLE_LOWER;
		}
		if (id.equals("wheat") || id.equals("carrots") || id.equals("potatoes") || id.equals("beetroots") || id.equals("torchflower_crop")) return CROP;
		if (id.equals("sweet_berry_bush")) return PLANT;
		if (id.equals("pale_hanging_moss")) return VINE;
		return classOf(id);
	}

	private static volatile IdentityHashMap<Block, Boolean> rooted;

	public static boolean rootedPlant(BlockState state) {
		IdentityHashMap<Block, Boolean> r = rooted;
		if (r == null) {
			r = new IdentityHashMap<>();
			for (Block block : BuiltInRegistries.BLOCK) {
				int k = classOfBlock(BuiltInRegistries.BLOCK.getKey(block).getPath(), block.defaultBlockState());
				if (k == PLANT || k == DOUBLE_LOWER || k == DOUBLE_UPPER || k == CROP) r.put(block, Boolean.TRUE);
			}
			rooted = r;
		}
		return r.containsKey(state.getBlock());
	}

	private static int markByModels(Pending p) {
		Minecraft mc = Minecraft.getInstance();
		BlockStateModelSet models = mc.getModelManager().getBlockStateModelSet();
		if (models == null) return 0;
		IdentityHashMap<TextureAtlasSprite, Boolean> seen = new IdentityHashMap<>();
		List<BlockStateModelPart> parts = new ArrayList<>();
		RandomSource random = RandomSource.create(0L);
		Direction[] dirs = Direction.values();
		int added = 0;
		for (Block block : BuiltInRegistries.BLOCK) {
			String id = BuiltInRegistries.BLOCK.getKey(block).getPath();
			for (BlockState state : block.getStateDefinition().getPossibleStates()) {
				int k = classOfBlock(id, state);
				if (k == 0) break;
				var model = models.get(state);
				for (long seed = 0; seed < 24; seed++) {
					random.setSeed(seed * 0x9E3779B97F4A7C15L + 1);
					parts.clear();
					model.collectParts(random, parts);
					for (BlockStateModelPart part : parts) {
						for (int d = 0; d <= dirs.length; d++) {
							for (BakedQuad quad : part.getQuads(d < dirs.length ? dirs[d] : null)) {
								var info = quad.materialInfo();
								TextureAtlasSprite sprite = info.sprite();
								ChunkSectionLayer layer = info.layer();
								if (layer == ChunkSectionLayer.TRANSLUCENT || layer == ChunkSectionLayer.SOLID && (k == LEAVES || k == VINE)) continue;
								if (seen.put(sprite, Boolean.TRUE) != null) continue;
								if (!sprite.atlasLocation().equals(TextureAtlas.LOCATION_BLOCKS)) continue;
								int pad = ((mcopt.metal.mixin.AtlasDoubleSpriteAccess) sprite).mcopt$adPadding();
								int sx = sprite.getX() + pad, sy = sprite.getY() + pad, sw = sprite.contents().width(), sh = sprite.contents().height();
								int cx = Math.min(p.w - 1, (sx + sw / 2) / p.cell), cy = Math.min(p.h - 1, (sy + sh / 2) / p.cell);
								if (p.classes[cy * p.w + cx] != 0) continue;
								mark(p.classes, p.w, p.h, p.cell, sx, sy, sw, sh, k);
								added++;
							}
						}
					}
				}
			}
		}
		return added;
	}

	static int classOf(String path) {
		String p = path.startsWith("block/") ? path.substring(6) : path;
		if (p.endsWith("_leaves")) return LEAVES;
		if (p.equals("vine") || p.startsWith("pale_hanging_moss")) return VINE;
		if (p.endsWith("_bottom") && isDouble(p.substring(0, p.length() - 7))) return DOUBLE_LOWER;
		if (p.endsWith("_top") && isDouble(p.substring(0, p.length() - 4))) return DOUBLE_UPPER;
		if (p.equals("sunflower_front") || p.equals("sunflower_back")) return DOUBLE_UPPER;
		if (p.matches("(wheat|carrots|potatoes|beetroots|torchflower_crop)_stage\\d+")) return CROP;
		if (p.endsWith("_sapling") || p.startsWith("sweet_berry_bush_stage")) return PLANT;
		return switch (p) {
			case "short_grass", "fern", "dead_bush", "bush", "firefly_bush", "short_dry_grass", "tall_dry_grass", "dandelion", "poppy",
				"blue_orchid", "allium", "azure_bluet", "red_tulip", "orange_tulip", "white_tulip", "pink_tulip", "oxeye_daisy", "cornflower",
				"lily_of_the_valley", "wither_rose", "torchflower", "open_eyeblossom", "closed_eyeblossom", "cactus_flower", "golden_dandelion",
				"open_eyeblossom_emissive", "firefly_bush_emissive" -> PLANT;
			default -> 0;
		};
	}

	private static boolean isDouble(String p) {
		return switch (p) {
			case "tall_grass", "large_fern", "lilac", "rose_bush", "peony", "sunflower" -> true;
			default -> false;
		};
	}

	static void frame(ClientLevel level, double camX, double camY, double camZ, float rain, float thunder, float partial) {
		if (ShadeBindings.ctx() == 0) return;
		if (pending != null) upload(pending);
		long now = System.nanoTime();
		double dt = lastNanos == 0 ? 0 : Math.min(0.25, (now - lastNanos) / 1e9);
		lastNanos = now;
		float leaves = Live.f("mcopt.shade.foliage.leaves", 1f, 0f, 3f), plants = Live.f("mcopt.shade.foliage.plants", 1f, 0f, 3f);
		boolean push = Live.b("mcopt.shade.foliage.push", true);
		float strength = 1f + 0.7f * rain + 1.0f * thunder;
		double speed = 0.85 + 0.25 * strength;
		phase0 = (phase0 + dt * 1.7 * speed) % TAU;
		phase1 = (phase1 + dt * 2.9 * speed) % TAU;
		phase2 = (phase2 + dt * 4.3 * speed) % TAU;
		phase3 = (phase3 + dt * 6.1 * speed) % TAU;
		gustPhase = (gustPhase + dt * 0.8 * speed) % TAU;
		double ls = speed * Live.f("mcopt.shade.foliage.leafSpeed", 0.5f, 0f, 2f);
		leafPrev[0] = leafNow[0]; leafPrev[1] = leafNow[1]; leafPrev[2] = leafNow[2]; leafPrev[3] = leafNow[3];
		leaf0 = (leaf0 + dt * 1.7 * ls) % TAU;
		leaf1 = (leaf1 + dt * 2.9 * ls) % TAU;
		leaf2 = (leaf2 + dt * 4.3 * ls) % TAU;
		leaf3 = (leaf3 + dt * 6.1 * ls) % TAU;
		float angle = mcopt.metal.shade.weather.ShadeWeather.ON ? mcopt.metal.shade.weather.ShadeWeather.windAngle() : 0.6f;

		try (MemoryStack stack = MemoryStack.stackPush()) {
			ByteBuffer b = stack.calloc(BYTES + 4).order(ByteOrder.nativeOrder());
			b.putFloat(0, (float) phase0).putFloat(4, (float) phase1).putFloat(8, (float) phase2).putFloat(12, (float) phase3);
			b.putFloat(16, (float) Math.cos(angle)).putFloat(20, strength).putFloat(24, (float) Math.sin(angle)).putFloat(28, (float) gustPhase);
			b.putFloat(32, LEAVES_AMP * leaves).putFloat(36, PLANT_AMP * plants).putFloat(40, VINE_AMP * leaves).putFloat(44, CROP_AMP * plants);
			int n = push && haveMap && level != null ? pushers(level, camX, camY, camZ, partial, b) : 0;
			boolean any = haveMap && (leaves > 0 || plants > 0 || n > 0);
			b.putFloat(48, any ? mapW : 0).putFloat(52, any ? mapH : 0).putFloat(56, n).putFloat(60, push ? 1f : 0f);
			b.putFloat(224, (float) leaf0).putFloat(228, (float) leaf1).putFloat(232, (float) leaf2).putFloat(236, (float) leaf3);
			leafNow[0] = (float) leaf0; leafNow[1] = (float) leaf1; leafNow[2] = (float) leaf2; leafNow[3] = (float) leaf3;
			b.putFloat(BYTES, Live.f("mcopt.shade.foliage.shadowSway", 1f, 0f, 1f));
			ShadeNative.swayFrame(MemoryUtil.memAddress(b));
		}
	}

	private static int pushers(ClientLevel level, double camX, double camY, double camZ, float partial, ByteBuffer b) {
		Entity[] best = new Entity[MAX_PUSHERS];
		double[] dist = new double[MAX_PUSHERS];
		int n = 0;
		for (Entity e : level.entitiesForRendering()) {
			if (!(e instanceof LivingEntity) || e.isSpectator() || e.isRemoved()) continue;
			double dx = e.getX() - camX, dy = e.getY() - camY, dz = e.getZ() - camZ, d = dx * dx + dy * dy + dz * dz;
			if (d > 24 * 24) continue;
			int i = n < MAX_PUSHERS ? n++ : MAX_PUSHERS;
			if (i == MAX_PUSHERS) {
				if (d >= dist[MAX_PUSHERS - 1]) continue;
				i = MAX_PUSHERS - 1;
			}
			while (i > 0 && dist[i - 1] > d) {
				best[i] = best[i - 1];
				dist[i] = dist[i - 1];
				i--;
			}
			best[i] = e;
			dist[i] = d;
		}
		for (int i = 0; i < n; i++) {
			Entity e = best[i];
			Vec3 p = e.getPosition(partial);
			int o = 64 + i * 16;
			b.putFloat(o, (float) (p.x - camX)).putFloat(o + 4, (float) (p.y - camY)).putFloat(o + 8, (float) (p.z - camZ))
				.putFloat(o + 12, e.getBbWidth() * 0.5f + 0.85f);
			b.putFloat(192 + i * 4, e.getBbHeight());
		}
		return n;
	}

	private static void upload(Pending p) {
		pending = null;
		int byModel = 0;
		if (Live.b("mcopt.shade.foliage.byModel", true)) {
			try {
				byModel = markByModels(p);
			} catch (RuntimeException e) {
				System.out.println("[mcopt] shade: foliage: the models' sprites could not be read (" + e + "); the name list alone");
			}
		}
		long tex;
		try (MemoryStack stack = MemoryStack.stackPush()) {
			tex = ShadeNative.textureCpu(ShadeBindings.ctx(), p.w, p.h, 1, MemoryUtil.memAddress(stack.UTF8("mcopt foliage classes")));
		}
		if (tex == 0) {
			System.out.println("[mcopt] shade: foliage: class map allocation failed; foliage stays still");
			return;
		}
		ByteBuffer px = MemoryUtil.memAlloc(p.w * p.h * 4);
		try {
			for (int i = 0; i < p.w * p.h; i++) px.putInt(i * 4, p.classes[i] & 255);
			ShadeNative.textureUpload(tex, 0, 0, 0, p.w, p.h, MemoryUtil.memAddress(px), p.w * 4);
		} finally {
			MemoryUtil.memFree(px);
		}
		ShadeNative.swayClasses(tex);
		ShadeNative.textureRelease(tex);
		haveMap = true;
		mapW = p.w;
		mapH = p.h;
		System.out.println(String.format(Locale.ROOT, "[mcopt] shade: foliage: %d moving sprites (+ %d from the blocks' models), class map %dx%d (%d px a texel)",
			p.sprites, byModel, p.w, p.h, p.cell));
	}
}
