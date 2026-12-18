package dox.autolala;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.DisconnectedScreen;
import net.minecraft.client.gui.screen.TitleScreen;
import net.minecraft.client.gui.screen.multiplayer.ConnectScreen;
import net.minecraft.client.network.ServerAddress;
import net.minecraft.client.network.ServerInfo;

import java.util.List;

public class AutoLalaMod implements ClientModInitializer {

    private static final String SERVER = "play.lalamc.fun";

    // Order: login -> lifesteal -> afk warp (no leading slash)
    private static final List<String> COMMANDS = List.of(
            "login WinnerDox7@pro",
            "server lifesteal",
            "warp afk"
    );

    private static final int WAIT = 100;          // 5 seconds, used for every wait
    private static final int JOIN_TIMEOUT = 400;  // 20 s to join, else retry
    private static final double MAX_DRIFT = 25.0; // blocks away from AFK spot = "left AFK"

    private boolean started = false;
    private int stage = 0;          // next command index; COMMANDS.size() = finished
    private int cmdTicks = -1;
    private int reconnectTicks = -1;
    private int attemptTicks = -1;
    private int retryTicks = -1;

    // AFK spot tracking
    private int anchorWait = -1;
    private boolean hasAnchor = false;
    private double ax, ay, az;

    @Override
    public void onInitializeClient() {
        ClientPlayConnectionEvents.JOIN.register((handler, sender, client) -> {
            reconnectTicks = -1;
            hasAnchor = false;
            anchorWait = -1;
            if (stage >= COMMANDS.size()) {
                // Already finished before, but we were moved (hub / kick): redo server + warp
                stage = 1;
            }
            cmdTicks = WAIT;
        });
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> {
            cmdTicks = -1;
            hasAnchor = false;
            anchorWait = -1;
        });
        ClientTickEvents.END_CLIENT_TICK.register(this::tick);
    }

    private void tick(MinecraftClient client) {
        boolean inGame = client.player != null && client.getNetworkHandler() != null;

        // 1) Run the commands. Timer only counts while no screen is open.
        if (cmdTicks >= 0 && inGame && client.currentScreen == null) {
            if (--cmdTicks < 0) {
                client.getNetworkHandler().sendChatCommand(COMMANDS.get(stage));
                stage++;
                if (stage < COMMANDS.size()) {
                    cmdTicks = WAIT;
                } else {
                    anchorWait = WAIT * 2; // let the warp finish, then remember the AFK spot
                }
            }
        }

        // 2) Remember the AFK spot once the warp has finished
        if (anchorWait >= 0 && inGame) {
            if (--anchorWait < 0) {
                ax = client.player.getX();
                ay = client.player.getY();
                az = client.player.getZ();
                hasAnchor = true;
                anchorWait = -1;
            }
        }

        // 3) If we are pulled away from the AFK spot, force /server lifesteal + /warp afk again
        if (hasAnchor && inGame && cmdTicks < 0 && stage >= COMMANDS.size()) {
            double dx = client.player.getX() - ax;
            double dy = client.player.getY() - ay;
            double dz = client.player.getZ() - az;
            if (dx * dx + dy * dy + dz * dz > MAX_DRIFT * MAX_DRIFT) {
                hasAnchor = false;
                stage = 1;
                cmdTicks = WAIT;
            }
        }

        // 4) Join watchdog: if not joined in time, leave the connecting screen and retry
        if (attemptTicks >= 0) {
            if (client.world != null) {
                attemptTicks = -1;
            } else if (++attemptTicks >= JOIN_TIMEOUT) {
                attemptTicks = -1;
                if (client.currentScreen instanceof ConnectScreen) {
                    client.setScreen(new TitleScreen());
                }
                retryTicks = WAIT;
            }
        }
        if (retryTicks >= 0 && --retryTicks < 0 && client.world == null) {
            connect(client);
            return;
        }

        // 5) First connect on game launch
        if (!started && client.currentScreen instanceof TitleScreen) {
            started = true;
            connect(client);
            return;
        }

        // 6) Reconnect after kick / failed connection
        if (started && client.world == null && client.currentScreen instanceof DisconnectedScreen) {
            if (reconnectTicks < 0) reconnectTicks = WAIT;
            if (--reconnectTicks < 0) {
                reconnectTicks = -1;
                connect(client);
            }
        }
    }

    private void connect(MinecraftClient client) {
        attemptTicks = 0;
        stage = 0;
        cmdTicks = -1;
        hasAnchor = false;
        anchorWait = -1;
        ServerAddress addr = ServerAddress.parse(SERVER);
        ServerInfo info = new ServerInfo("AutoLala", SERVER, ServerInfo.ServerType.OTHER);
        info.setResourcePackPolicy(ServerInfo.ResourcePackPolicy.ENABLED);
        ConnectScreen.connect(new TitleScreen(), client, addr, info, false, null);
    }
}
