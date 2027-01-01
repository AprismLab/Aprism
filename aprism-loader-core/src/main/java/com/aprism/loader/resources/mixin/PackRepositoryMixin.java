package com.aprism.loader.resources.mixin;

import java.util.Set;

import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.aprism.loader.resources.AprismResourcePacks;

/**
 * Appends the Aprism mod repository source to every Minecraft
 * {@code PackRepository} (client, integrated server, dedicated server).
 *
 * <p>{@code PackRepository.sources} is an immutable {@code Set.copyOf}
 * snapshot, so the field is replaced rather than mutated. The injected source
 * contributes one required, fixed-position pack per mod that shipped
 * {@code assets/} or {@code data/} resources; the repository automatically
 * selects required packs during {@code rebuildSelected} (v26.11-Alpha.1).
 *
 * @author AprismLab@StarsailsClover
 */
@Mixin(targets = "net.minecraft.server.packs.repository.PackRepository")
public abstract class PackRepositoryMixin {

    @Shadow
    @Final
    @Mutable
    private Set<Object> sources;

    @Inject(method = "<init>", at = @At("RETURN"))
    private void aprism$attachResourcePacks(CallbackInfo ci) {
        this.sources = AprismResourcePacks.withRepositorySource(this.sources);
    }
}
