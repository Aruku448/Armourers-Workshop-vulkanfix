package moe.plushie.armourers_workshop.core.client.gui;

import com.apple.library.foundation.NSString;
import com.apple.library.uikit.UIColor;
import moe.plushie.armourers_workshop.core.client.gui.widget.ClientMenuScreen;
import moe.plushie.armourers_workshop.core.client.gui.widget.MenuWindow;
import moe.plushie.armourers_workshop.core.client.gui.widget.NotificationDialog;
import moe.plushie.armourers_workshop.core.menu.ContainerMenu;
import moe.plushie.armourers_workshop.core.network.ExecuteAlertPacket;
import net.minecraft.client.Minecraft;

public class ServerAlertWindow extends MenuWindow<ContainerMenu> {

    private final ExecuteAlertPacket alertPacket;
    private ClientMenuScreen screen;

    public ServerAlertWindow(ExecuteAlertPacket alertPacket) {
        super(ClientMenuScreen.createEmptyMenu(), ClientMenuScreen.createEmptyInventory(), new NSString(alertPacket.title()));
        this.titleView.removeFromSuperview();
        this.inventoryView.removeFromSuperview();
        this.alertPacket = alertPacket;
    }

    @Override
    public void init() {
        var dialog = new NotificationDialog();
        dialog.setTitle(new NSString(alertPacket.title()));
        dialog.setMessage(new NSString(alertPacket.message()));
        if (alertPacket.type() == 1) {
            dialog.setMessageColor(UIColor.of(0xffff5555));
        }
        dialog.setConfirmText(new NSString(alertPacket.confirm()));
        dialog.sizeToFit();
        dialog.showInView(this, this::dismiss);
    }

    public void showInScreen() {
        var gui = Minecraft.getInstance().gui;
        screen = new ClientMenuScreen(this, alertPacket.title()) {
            @Override
            public void onClose() {
                dismiss();
            }
        };
        if (gui.screen() == null) {
            // A first screen must also release the mouse and pressed keys.
            gui.setScreen(screen);
        } else {
            // NeoForge keeps the parent alive and extracts it behind this layer.
            gui.pushScreenLayer(screen);
        }
    }

    public void dismiss() {
        var gui = Minecraft.getInstance().gui;
        if (screen != null && gui.screen() == screen) {
            gui.popScreenLayer();
            screen = null;
        }
    }
}
