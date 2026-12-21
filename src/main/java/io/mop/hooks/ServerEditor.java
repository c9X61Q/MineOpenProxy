package io.mop.hooks;

import io.mop.InstallScreen;
import net.minecraft.client.gui.components.*;
import net.minecraft.client.gui.screens.*;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ManageServerScreen.class)
abstract class ServerEditor extends Screen {
    @Shadow private EditBox ipEdit;
    @Shadow private EditBox nameEdit;
    @Unique private String mop$address;
    @Unique private String mop$name;

    protected ServerEditor(Component title) { super(title); }

    @Inject(method = "init", at = @At("TAIL"))
    private void mop$button(CallbackInfo ci) {
        if (mop$address != null) {
            nameEdit.setValue(mop$name);
            ipEdit.setValue(mop$address);
            mop$address = null;
        }
        ipEdit.setWidth(142);
        addRenderableWidget(Button.builder(Component.literal("代理…"), b -> {
            mop$address = ipEdit.getValue();
            mop$name = nameEdit.getValue();
            minecraft.gui.setScreen(InstallScreen.open(this, mop$address));
        }).bounds(ipEdit.getX() + 146, ipEdit.getY(), 54, 20).build());
    }
}
