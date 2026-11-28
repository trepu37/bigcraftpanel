package dev.rut9.mixin;

import dev.rut9.ui.ChatT9;
import net.minecraft.client.gui.Click;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.ChatScreen;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.client.input.KeyInput;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Хуки в ванильный ChatScreen (Yarn, Minecraft 1.21.11). Вся логика — в ChatT9.
 * С 1.21.9 клавиши и мышь приходят объектами KeyInput / Click, а не набором int/double.
 */
@Mixin(ChatScreen.class)
public abstract class ChatScreenMixin {
    @Shadow protected TextFieldWidget chatField;

    @Inject(method = "init", at = @At("TAIL"))
    private void rut9$init(CallbackInfo ci) {
        ChatT9.get().onOpen(this.chatField);
    }

    @Inject(method = "render", at = @At("TAIL"))
    private void rut9$render(DrawContext context, int mouseX, int mouseY, float delta, CallbackInfo ci) {
        ChatT9.get().onRender(this.chatField, context, mouseX, mouseY);
    }

    @Inject(method = "keyPressed", at = @At("HEAD"), cancellable = true)
    private void rut9$keyPressed(KeyInput input, CallbackInfoReturnable<Boolean> cir) {
        if (ChatT9.get().onKey(this.chatField, input.key(), input.modifiers())) cir.setReturnValue(true);
    }

    @Inject(method = "mouseClicked", at = @At("HEAD"), cancellable = true)
    private void rut9$mouseClicked(Click click, boolean doubled, CallbackInfoReturnable<Boolean> cir) {
        if (ChatT9.get().onMouse(this.chatField, click.x(), click.y(), click.button())) cir.setReturnValue(true);
    }
}
