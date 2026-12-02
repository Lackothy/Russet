package com.lackothy.russet.mixin.fabulous;

import com.lackothy.russet.fabulous.Glow;
import net.minecraft.client.particle.SingleQuadParticle;
import net.minecraft.client.renderer.state.level.QuadParticleRenderState;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import org.joml.Quaternionf;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(SingleQuadParticle.class)
abstract class GlowParticleMixin {

    @Shadow
    protected float alpha;

    @Shadow
    protected TextureAtlasSprite sprite;

    @Shadow
    public abstract float getQuadSize(float partialTick);

    @Inject(method = "extractRotatedQuad(Lnet/minecraft/client/renderer/state/level/QuadParticleRenderState;Lorg/joml/Quaternionf;FFFF)V",
        at = @At("HEAD"))
    private void russet$glowBegin(QuadParticleRenderState state, Quaternionf rotation, float x, float y, float z, float partialTick,
                                  CallbackInfo ci) {
        Glow.begin((SingleQuadParticle) (Object) this);
    }

    @ModifyArg(method = "extractRotatedQuad(Lnet/minecraft/client/renderer/state/level/QuadParticleRenderState;Lorg/joml/Quaternionf;FFFF)V",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/state/level/QuadParticleRenderState;add(Lnet/minecraft/client/particle/SingleQuadParticle$Layer;FFFFFFFFFFFFII)V"),
        index = 13)
    private int russet$glowColour(int colour) {
        return Glow.colour(colour);
    }

    @ModifyArg(method = "extractRotatedQuad(Lnet/minecraft/client/renderer/state/level/QuadParticleRenderState;Lorg/joml/Quaternionf;FFFF)V",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/state/level/QuadParticleRenderState;add(Lnet/minecraft/client/particle/SingleQuadParticle$Layer;FFFFFFFFFFFFII)V"),
        index = 14)
    private int russet$glowLight(int packed) {
        return Glow.light((SingleQuadParticle) (Object) this, packed);
    }

    @Inject(method = "extractRotatedQuad(Lnet/minecraft/client/renderer/state/level/QuadParticleRenderState;Lorg/joml/Quaternionf;FFFF)V",
        at = @At("TAIL"))
    private void russet$halo(QuadParticleRenderState state, Quaternionf rotation, float x, float y, float z, float partialTick,
                             CallbackInfo ci) {
        Glow.after((SingleQuadParticle) (Object) this, state, rotation, x, y, z, getQuadSize(partialTick), alpha, sprite);
    }
}
