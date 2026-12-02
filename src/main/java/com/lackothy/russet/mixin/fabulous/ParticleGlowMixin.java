package com.lackothy.russet.mixin.fabulous;

import com.lackothy.russet.fabulous.Glow;
import net.minecraft.client.particle.Particle;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

@Mixin(Particle.class)
abstract class ParticleGlowMixin implements Glow.Marked {

    @Unique
    private int russet$glow;

    @Override
    public int russet$glow() {
        return russet$glow;
    }

    @Override
    public void russet$setGlow(int glow) {
        russet$glow = glow;
    }
}
