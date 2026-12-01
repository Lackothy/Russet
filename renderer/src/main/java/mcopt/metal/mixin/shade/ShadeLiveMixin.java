package mcopt.metal.mixin.shade;

import mcopt.metal.shade.ShadeLive;
import net.minecraft.client.renderer.ShaderManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ShaderManager.class)
abstract class ShadeLiveMixin {
	@Inject(method = "apply", at = @At("TAIL"))
	private void mcopt$shadeLive(CallbackInfo ci) {
		ShadeLive.applied();
	}
}
