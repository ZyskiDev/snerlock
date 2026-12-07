package social.imnotvery.snerlock.client.mixin;

import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.ClientPacketListener;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import social.imnotvery.snerlock.client.SnerlockClient;

@Mixin(ClientPacketListener.class)
public class CoreProtectCommandMixin {
    @Inject(method = "sendUnattendedCommand", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/multiplayer/ClientPacketListener;send(Lnet/minecraft/network/protocol/Packet;)V"))
    private void onChatLinkCommand(String command, Screen returnScreen, CallbackInfo ci) {
        SnerlockClient.getCoreProtectHistory().handleCommand(command);
    }
}
