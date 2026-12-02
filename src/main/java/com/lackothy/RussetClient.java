package com.lackothy;

import com.lackothy.russet.fabulous.CaveDust;
import com.lackothy.russet.fabulous.DynamicLights;
import com.lackothy.russet.fabulous.Glow;
import com.lackothy.russet.pack.PackDownloads;
import com.lackothy.russet.rain.loaders.fabric.FabricEntrypoint;
import com.lackothy.russet.pack.RussetPack;
import com.lackothy.russet.video.VideoOptions;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.loader.api.FabricLoader;

public final class RussetClient implements ClientModInitializer {

    @Override
    public void onInitializeClient() {
        VideoOptions.load();
        Glow.init();
        new FabricEntrypoint().onInitializeClient();
        ClientTickEvents.END_CLIENT_TICK.register(mc -> {
            CaveDust.tick(mc);
            DynamicLights.tick(mc);
            Glow.tick(mc);
        });
        PackDownloads.start(FabricLoader.getInstance().getGameDir().resolve(RussetPack.FOLDER));
        Russet.LOG.info("Russet loaded");
    }
}
