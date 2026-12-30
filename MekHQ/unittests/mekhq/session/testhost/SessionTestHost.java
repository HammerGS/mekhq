/*
 * Copyright (C) 2026 The MegaMek Team. All Rights Reserved.
 *
 * This file is part of MekHQ.
 *
 * MekHQ is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License (GPL),
 * version 3 or (at your option) any later version,
 * as published by the Free Software Foundation.
 *
 * MekHQ is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty
 * of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.
 * See the GNU General Public License for more details.
 *
 * A copy of the GPL should have been included with this project;
 * if not, see <https://www.gnu.org/licenses/>.
 *
 * NOTICE: The MegaMek organization is a non-profit group of volunteers
 * creating free software for the BattleTech community.
 *
 * MechWarrior, BattleMech, `Mech and AeroTech are registered trademarks
 * of The Topps Company, Inc. All Rights Reserved.
 *
 * Catalyst Game Labs and the Catalyst Game Labs logo are trademarks of
 * InMediaRes Productions, LLC.
 *
 * MechWarrior Copyright Microsoft Corporation. MekHQ was created under
 * Microsoft's "Game Content Usage Rules"
 * <https://www.xbox.com/en-US/developers/rules> and it is not endorsed by or
 * affiliated with Microsoft.
 */
package mekhq.session.testhost;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CountDownLatch;

import mekhq.MHQConstants;
import mekhq.session.CampaignSessionHost;
import mekhq.session.ConnectedPlayer;
import mekhq.session.HostSettings;
import mekhq.session.SessionHostListener;
import mekhq.session.SessionLimits;
import mekhq.session.SessionMessage.LookHere;
import mekhq.session.SessionMessage.SnapshotReason;

/**
 * A developer tool, not part of MekHQ: hosts a saved campaign from a machine with no screen, so joining can be tested
 * over a real internet connection. Players join it from their normal MekHQ.
 *
 * <p>It never opens the save as a campaign, so nothing the GM does in MekHQ's window can be tested with it.</p>
 *
 * <p>Usage: {@code SessionTestHost <save file> [port]}. The session password comes from the
 * {@value #PASSWORD_VARIABLE} environment variable, and it will not start without one.</p>
 */
public final class SessionTestHost implements SessionHostListener {
    static final String PASSWORD_VARIABLE = "MEKHQ_SESSION_PASSWORD";
    private static final String GM_NAME = "Test Host";
    private static final String HELP = "Commands: players, send (read the save again and send it), kick <name>, stop";

    private final Path saveFile;
    private final PrintStream output;
    private final CampaignSessionHost host;
    private final SaveFileCopy firstCopy;

    /**
     * @param saveFile the campaign save to host
     * @param port     the port to listen on; 0 picks any free port
     * @param password the session password
     * @param output   where to report what happens
     *
     * @throws IOException if the save cannot be read
     */
    SessionTestHost(Path saveFile, int port, String password, PrintStream output) throws IOException {
        this.saveFile = saveFile;
        this.output = output;
        firstCopy = SaveFileCopy.read(saveFile);
        String version = MHQConstants.VERSION.toString();
        host = new CampaignSessionHost(new HostSettings(port, password, SessionLimits.DEFAULT_MAX_PLAYERS, GM_NAME,
              firstCopy.campaignName(), version, version), this, Runnable::run);
    }

    /**
     * @param arguments the save file, then optionally the port
     *
     * @throws Exception if the session cannot start
     */
    public static void main(String... arguments) throws Exception {
        String password = System.getenv(PASSWORD_VARIABLE);
        if ((arguments.length == 0) || (password == null) || password.isBlank()) {
            System.out.println("Usage: SessionTestHost <save file> [port], with the password in " + PASSWORD_VARIABLE);
            System.exit(1);
        }
        int port = (arguments.length > 1) ? Integer.parseInt(arguments[1]) : SessionLimits.DEFAULT_PORT;
        SessionTestHost testHost = new SessionTestHost(Path.of(arguments[0]), port, password, System.out);
        testHost.start();
        Runtime.getRuntime().addShutdownHook(new Thread(testHost::stop));

        BufferedReader input = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8));
        String line = input.readLine();
        while ((line != null) && testHost.run(line.strip())) {
            line = input.readLine();
        }
        if (line == null) {
            // Started with no console, for example as a service: keep hosting until the process is stopped
            new CountDownLatch(1).await();
        }
        System.exit(0);
    }

    /**
     * Opens the port and gets the first copy ready.
     *
     * @throws IOException if the port cannot be opened
     */
    void start() throws IOException {
        host.start();
        publish(firstCopy, SnapshotReason.CONNECT);
        output.printf("Hosting '%s' on port %d, MekHQ %s%n%s%n", firstCopy.campaignName(), host.getPort(),
              MHQConstants.VERSION, HELP);
    }

    /** Ends the session. */
    void stop() {
        host.stop();
    }

    /**
     * @return the port players join on
     */
    int getPort() {
        return host.getPort();
    }

    /**
     * Runs one typed command.
     *
     * @param command what was typed
     *
     * @return {@code false} if the host should stop
     */
    boolean run(String command) {
        if (command.equals("stop")) {
            return false;
        }
        if (command.equals("players")) {
            listPlayers();
        } else if (command.equals("send")) {
            sendAgain();
        } else if (command.startsWith("kick ")) {
            String name = command.substring("kick ".length()).strip();
            output.println(host.kick(name) ? ("Kicked " + name) : ("No player named " + name));
        } else if (!command.isEmpty()) {
            output.println(HELP);
        }
        return true;
    }

    private void listPlayers() {
        List<ConnectedPlayer> players = host.getPlayers();
        output.println(players.size() + " players");
        for (ConnectedPlayer player : players) {
            output.printf("  %s from %s, on tab '%s', copy %d, ping %d ms%n", player.name(), player.address(),
                  player.tab(), player.snapshotSeq(), player.pingMillis());
        }
    }

    private void sendAgain() {
        try {
            publish(SaveFileCopy.read(saveFile), SnapshotReason.MANUAL);
        } catch (IOException exception) {
            output.println("Not sent: " + exception.getMessage());
        }
    }

    private void publish(SaveFileCopy copy, SnapshotReason reason) throws IOException {
        long number = host.publishSnapshot(reason, copy.campaignDate(), copy.zippedSave());
        output.printf("Copy %d ready: date %s, %,d bytes zipped%n", number, copy.campaignDate(),
              copy.zippedSave().length);
    }

    @Override
    public void playerJoined(ConnectedPlayer player) {
        output.println(player.name() + " joined from " + player.address());
        host.sendLatestSnapshot(player.name(), SnapshotReason.CONNECT);
    }

    @Override
    public void playerLeft(String playerName, String reason) {
        output.println(playerName + " left: " + reason);
    }

    @Override
    public void presenceChanged(ConnectedPlayer player) {
        // Shown by the players command; printing every move would bury everything else
    }

    @Override
    public void snapshotRequested(String playerName) {
        output.println(playerName + " asked for a fresh copy");
        host.sendLatestSnapshot(playerName, SnapshotReason.REQUESTED);
    }

    @Override
    public void lookHereReceived(LookHere lookHere) {
        output.println(lookHere.from() + " says look at '" + lookHere.tab() + "' " + lookHere.selection());
    }
}
