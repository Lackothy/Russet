package com.lackothy.russet.fabulous;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.SingleQuadParticle;
import net.minecraft.util.LightCoordsUtil;
import net.minecraft.world.entity.Entity;

final class GlowParticle extends SingleQuadParticle {

    private final Entity bolt;
    private final float strength;

    GlowParticle(ClientLevel level, Entity bolt, double height, float size, float strength) {
        super(level, bolt.getX(), bolt.getY() + height, bolt.getZ(), Glow.anySprite());
        this.bolt = bolt;
        this.strength = strength;
        this.quadSize = size;
        this.gravity = 0;
        this.hasPhysics = false;
        this.lifetime = 200;
        this.xd = 0;
        this.yd = 0;
        this.zd = 0;
        shine(1);
    }

    @Override
    public void tick() {
        if (bolt.isRemoved() || age++ >= lifetime || !Glow.boltsGlow(Minecraft.getInstance())) {
            remove();
            return;
        }
        shine(age < 3 ? 1 : 0.6F + 0.4F * random.nextFloat());
    }

    private void shine(float stroke) {
        float k = strength * stroke;
        setColor(Glow.BOLT_R * k, Glow.BOLT_G * k, Glow.BOLT_B * k);
    }

    @Override
    protected int getLightCoords(float partialTick) {
        return LightCoordsUtil.FULL_BRIGHT;
    }

    @Override
    protected Layer getLayer() {
        return Glow.HALO;
    }

    @Override
    protected float getU0() {
        return 0;
    }

    @Override
    protected float getU1() {
        return 1;
    }

    @Override
    protected float getV0() {
        return 0;
    }

    @Override
    protected float getV1() {
        return 1;
    }
}
