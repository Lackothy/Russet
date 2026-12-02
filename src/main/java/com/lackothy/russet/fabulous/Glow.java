package com.lackothy.russet.fabulous;

import com.lackothy.Russet;
import com.mojang.renderpearl.api.pipeline.BlendFunction;
import com.mojang.renderpearl.api.pipeline.ColorTargetState;
import com.mojang.renderpearl.api.pipeline.CompareOp;
import com.mojang.renderpearl.api.pipeline.DepthStencilState;
import com.mojang.renderpearl.api.pipeline.RenderPipeline;
import java.util.Collections;
import java.util.Set;
import java.util.WeakHashMap;
import com.lackothy.russet.rain.particle.CustomParticle;
import mcopt.metal.shade.Shade;
import mcopt.metal.shade.ShadeConfig;
import mcopt.metal.shade.weather.ShadeWeather;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.Particle;
import net.minecraft.client.particle.SingleQuadParticle;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.state.level.QuadParticleRenderState;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.data.AtlasIds;
import net.minecraft.server.level.ParticleStatus;
import net.minecraft.util.ARGB;
import net.minecraft.util.LightCoordsUtil;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LightningBolt;
import org.joml.Quaternionf;

public final class Glow {

    public static final RenderPipeline PIPELINE = RenderPipelines.register(RenderPipeline.builder(RenderPipelines.PARTICLE_SNIPPET)
        .withLocation(Russet.id("pipeline/particle_glow"))
        .withColorTargetState(new ColorTargetState(BlendFunction.LIGHTNING))
        .withDepthStencilState(new DepthStencilState(CompareOp.GREATER_THAN, false))
        .build());
    static final SingleQuadParticle.Layer HALO = new SingleQuadParticle.Layer(true, Russet.id("textures/misc/glow.png"), PIPELINE,
        RenderPipelines.OIT_PARTICLE);
    static final SingleQuadParticle.Layer COPY = new SingleQuadParticle.Layer(true, TextureAtlas.LOCATION_PARTICLES, PIPELINE,
        RenderPipelines.OIT_PARTICLE);

    public static final int NONE = 0;
    public static final int DUST = 1;

    private static final double[] BOLT_HEIGHT = {1, 12, 26, 42, 60};
    private static final float[] BOLT_SIZE = {6, 6, 7, 8, 9};
    private static final float[] BOLT_STRENGTH = {0.4F, 0.24F, 0.18F, 0.13F, 0.08F};
    static final float BOLT_R = 0.70F;
    static final float BOLT_G = 0.78F;
    static final float BOLT_B = 1.0F;

    private static final Set<Entity> BOLTS = Collections.newSetFromMap(new WeakHashMap<>());

    static boolean dustPending;

    private static boolean loggedEffect;
    private static boolean loggedDust;
    private static boolean loggedBolt;

    private static boolean ember;
    private static final float EMBER_R = 1.0F;
    private static final float EMBER_G = 0.55F;
    private static final float EMBER_B = 0.2F;

    private Glow() {
    }

    public interface Marked {
        int russet$glow();

        void russet$setGlow(int glow);
    }

    public static void init() {
    }

    public static boolean on() {
        return Shade.on();
    }

    private static boolean withoutHdr() {
        return on() && !ShadeConfig.HDR;
    }

    private static boolean halos() {
        return on() && !Minecraft.getInstance().options.improvedTransparency().get();
    }

    public static void made(Particle particle) {
        if (dustPending && particle != null) {
            ((Marked) particle).russet$setGlow(DUST);
        }
    }

    public static void begin(SingleQuadParticle particle) {
        ember = on() && particle instanceof CustomParticle rain
            && (rain.data.id.equals("dust") || rain.data.id.equals("skittering_dust"));
        if (ember && !loggedDust) {
            loggedDust = true;
            System.out.println("[Russet] Glow: desert dust glowing as embers");
        }
    }

    public static int colour(int colour) {
        if (!ember) {
            return colour;
        }
        return ARGB.color(ARGB.alpha(colour), Math.round(Mth.lerp(0.85F, ARGB.red(colour), 255 * EMBER_R)),
            Math.round(Mth.lerp(0.85F, ARGB.green(colour), 255 * EMBER_G)), Math.round(Mth.lerp(0.85F, ARGB.blue(colour), 255 * EMBER_B)));
    }

    public static int light(SingleQuadParticle particle, int packed) {
        if (!on()) {
            return packed;
        }
        if (particle instanceof EffectParticle || ember || ((Marked) particle).russet$glow() == DUST) {
            return LightCoordsUtil.FULL_BRIGHT;
        }
        if (particle instanceof GlowParticle) {
            return packed;
        }
        return flashLight(packed);
    }

    public static void after(SingleQuadParticle particle, QuadParticleRenderState state, Quaternionf q, float x, float y, float z,
                             float size, float alpha, TextureAtlasSprite sprite) {
        if (!halos()) {
            return;
        }
        if (particle instanceof EffectParticle) {
            if (!loggedEffect) {
                loggedEffect = true;
                System.out.println("[Russet] Glow: effect particles glowing");
            }
            float core = 0.5F * alpha;
            copy(state, q, x, y, z, size, sprite, core, core, core);
        } else if (ember) {
            float core = 0.8F * alpha;
            copy(state, q, x, y, z, size, sprite, EMBER_R * core, EMBER_G * core, EMBER_B * core);
        } else if (((Marked) particle).russet$glow() == DUST) {
            float core = 0.4F * alpha;
            copy(state, q, x, y, z, size, sprite, core, 0.95F * core, 0.85F * core);
        }
    }

    public static int flashLight(int packed) {
        float flash = withoutHdr() ? ShadeWeather.afterglow() : 0;
        if (flash <= 0) {
            return packed;
        }
        int sky = LightCoordsUtil.smoothSky(packed);
        float level = sky / 240.0F;
        float curve = level / (4 - 3 * level);
        int raised = Math.round(240 * Math.min(flash, 1) * curve * curve);
        return raised > LightCoordsUtil.smoothBlock(packed) ? LightCoordsUtil.smoothPack(raised, sky) : packed;
    }

    static void halo(QuadParticleRenderState state, Quaternionf q, float x, float y, float z, float size, float r, float g, float b) {
        state.add(HALO, x, y, z, q.x, q.y, q.z, q.w, size, 0, 1, 0, 1,
            ARGB.colorFromFloat(1, Math.min(r, 1), Math.min(g, 1), Math.min(b, 1)), LightCoordsUtil.FULL_BRIGHT);
    }

    private static void copy(QuadParticleRenderState state, Quaternionf q, float x, float y, float z, float size,
                             TextureAtlasSprite s, float r, float g, float b) {
        state.add(COPY, x, y, z, q.x, q.y, q.z, q.w, size, s.getU0(), s.getU1(), s.getV0(), s.getV1(),
            ARGB.colorFromFloat(1, Math.min(r, 1), Math.min(g, 1), Math.min(b, 1)), LightCoordsUtil.FULL_BRIGHT);
    }

    static TextureAtlasSprite anySprite() {
        return Minecraft.getInstance().getAtlasManager().getAtlasOrThrow(AtlasIds.PARTICLES).missingSprite();
    }

    static boolean boltsGlow(Minecraft mc) {
        return withoutHdr() && halos() && !mc.options.hideLightningFlash().get()
            && mc.options.particles().get() != ParticleStatus.MINIMAL;
    }

    public static void tick(Minecraft mc) {
        ClientLevel level = mc.level;
        if (level == null || mc.isPaused() || !boltsGlow(mc)) {
            return;
        }
        for (Entity e : level.entitiesForRendering()) {
            if (e instanceof LightningBolt && BOLTS.add(e)) {
                if (!loggedBolt) {
                    loggedBolt = true;
                    System.out.println("[Russet] Glow: halos up a lightning bolt");
                }
                for (int i = 0; i < BOLT_HEIGHT.length; i++) {
                    mc.particleEngine.add(new GlowParticle(level, e, BOLT_HEIGHT[i], BOLT_SIZE[i], BOLT_STRENGTH[i]));
                }
            }
        }
    }
}
