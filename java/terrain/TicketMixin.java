package horizon.terrain.mixin;

import horizon.terrain.*;
import net.minecraft.core.SectionPos;
import net.minecraft.server.level.*;
import net.minecraft.world.level.TicketStorage;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(DistanceManager.class)
abstract class TicketMixin implements ArrivalPacer.Owner {
    @Shadow @Final private TicketStorage ticketStorage;
    @Unique private int horizon$view;
    @Unique private FlightPath horizon$path;

    @Inject(method = "updatePlayerTickets", at = @At("RETURN"), require = 0)
    private void horizon$distance(int view, CallbackInfo ci) {
        horizon$view = view;
    }

    @Inject(method = "addPlayer", at = @At("RETURN"), require = 0)
    private void horizon$advance(SectionPos pos, ServerPlayer player, CallbackInfo ci) {
        if (!Terrain.enabled || !GenerationPipeline.parallel()) return;
        if (horizon$path == null) horizon$path = new FlightPath();
        horizon$path.moved(player, pos.x(), pos.z(), horizon$view, ticketStorage);
    }

    // This completion callback runs on the main thread. Once the arrival
    // square becomes FULL the normal four slots can recycle hundreds of
    // times within a tick. Let the next tick recycle those slots instead.
    @Redirect(method = "lambda$runAllUpdates$2", require = 0, at = @At(value = "INVOKE",
            target = "Lnet/minecraft/server/level/ThrottlingChunkTaskDispatcher;release(JLjava/lang/Runnable;Z)V"))
    private void horizon$completed(ThrottlingChunkTaskDispatcher dispatcher, long pos, Runnable done, boolean clear) {
        if (!clear && horizon$path != null && Terrain.enabled
                && horizon$path.pacer.hold(() -> dispatcher.release(pos, done, false))) {
            FlightPath.paced.increment();
            return;
        }
        dispatcher.release(pos, done, clear);
    }

    // Keep completions ahead of any movement cancellations or resubmissions.
    @Inject(method = {"addPlayer", "removePlayer", "updatePlayerTickets"}, at = @At("HEAD"), require = 0)
    private void horizon$flush(CallbackInfo ci) {
        if (horizon$path != null) horizon$path.pacer.flush();
    }

    @Override public void horizon$release() {
        if (horizon$path != null) horizon$path.pacer.advance();
    }
}
