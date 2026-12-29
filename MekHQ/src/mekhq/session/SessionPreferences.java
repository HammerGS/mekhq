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
package mekhq.session;

import java.util.prefs.BackingStoreException;
import java.util.prefs.Preferences;

import jakarta.annotation.Nullable;
import megamek.logging.MMLogger;

/**
 * Remembers what was last typed into the Host and Join dialogs, so they open with it next time, even after MekHQ
 * restarts. Stored with MekHQ's other user settings.
 *
 * <p>Passwords are never stored. They would sit on disk as plain text.</p>
 */
public final class SessionPreferences {
    private static final MMLogger LOGGER = MMLogger.create(SessionPreferences.class);
    private static final String NODE = "mekhq/prefs/session";
    private static final String HOST_GM_NAME = "hostGmName";
    private static final String HOST_PORT = "hostPort";
    private static final String HOST_MAX_PLAYERS = "hostMaxPlayers";
    private static final String HOST_TIMER_MINUTES = "hostTimerMinutes";
    private static final String JOIN_ADDRESS = "joinAddress";
    private static final String JOIN_PORT = "joinPort";
    private static final String JOIN_NAME = "joinName";
    private static final String REHOST_CAMPAIGN = "rehostCampaign";
    private static final String REHOST_HAD_PASSWORD = "rehostHadPassword";

    /**
     * What the GM last hosted with.
     *
     * @param gmName       the GM's name
     * @param port         the port
     * @param maxPlayers   the most players allowed
     * @param timerMinutes how often a fresh copy is sent; 0 for never
     */
    public record HostChoices(String gmName, int port, int maxPlayers, int timerMinutes) {}

    /**
     * What a player last joined with.
     *
     * @param address the GM's address
     * @param port    the port
     * @param name    the player's name
     */
    public record JoinChoices(String address, int port, String name) {}

    /**
     * A session that was still running when MekHQ closed, so MekHQ can offer to host it again on the next start.
     *
     * @param campaignName the hosted campaign's name, which its save files start with
     * @param hadPassword  {@code true} if it had a password, which is not stored and must be typed again
     */
    public record Rehost(String campaignName, boolean hadPassword) {}

    private SessionPreferences() {}

    private static Preferences node() {
        return Preferences.userRoot().node(NODE);
    }

    /**
     * @param defaults what to use for anything never saved
     *
     * @return the host settings saved last, with the defaults for anything never saved
     */
    public static HostChoices loadHost(HostChoices defaults) {
        Preferences node = node();
        return new HostChoices(node.get(HOST_GM_NAME, defaults.gmName()),
              node.getInt(HOST_PORT, defaults.port()),
              node.getInt(HOST_MAX_PLAYERS, defaults.maxPlayers()),
              node.getInt(HOST_TIMER_MINUTES, defaults.timerMinutes()));
    }

    /**
     * @param choices the host settings to remember
     */
    public static void saveHost(HostChoices choices) {
        Preferences node = node();
        node.put(HOST_GM_NAME, choices.gmName());
        node.putInt(HOST_PORT, choices.port());
        node.putInt(HOST_MAX_PLAYERS, choices.maxPlayers());
        node.putInt(HOST_TIMER_MINUTES, choices.timerMinutes());
        flush(node);
    }

    /**
     * @param defaults what to use for anything never saved
     *
     * @return the join settings saved last, with the defaults for anything never saved
     */
    public static JoinChoices loadJoin(JoinChoices defaults) {
        Preferences node = node();
        return new JoinChoices(node.get(JOIN_ADDRESS, defaults.address()),
              node.getInt(JOIN_PORT, defaults.port()),
              node.get(JOIN_NAME, defaults.name()));
    }

    /**
     * @param choices the join settings to remember
     */
    public static void saveJoin(JoinChoices choices) {
        Preferences node = node();
        node.put(JOIN_ADDRESS, choices.address());
        node.putInt(JOIN_PORT, choices.port());
        node.put(JOIN_NAME, choices.name());
        flush(node);
    }

    /**
     * Remembers that a session is running, so it can be offered again if MekHQ closes before the GM stops it.
     *
     * @param campaignName the hosted campaign's name
     * @param hadPassword  {@code true} if the session has a password
     */
    public static void saveRehost(String campaignName, boolean hadPassword) {
        Preferences node = node();
        node.put(REHOST_CAMPAIGN, campaignName);
        node.putBoolean(REHOST_HAD_PASSWORD, hadPassword);
        flush(node);
    }

    /**
     * Forgets the running session, because the GM ended it on purpose or chose not to host it again.
     */
    public static void clearRehost() {
        Preferences node = node();
        node.remove(REHOST_CAMPAIGN);
        node.remove(REHOST_HAD_PASSWORD);
        flush(node);
    }

    /**
     * @return the session that was still running when MekHQ last closed, or {@code null} if there was none
     */
    public static @Nullable Rehost loadRehost() {
        Preferences node = node();
        String campaignName = node.get(REHOST_CAMPAIGN, "");
        if (campaignName.isBlank()) {
            return null;
        }
        return new Rehost(campaignName, node.getBoolean(REHOST_HAD_PASSWORD, false));
    }

    private static void flush(Preferences node) {
        try {
            node.flush();
        } catch (BackingStoreException exception) {
            // Not worth bothering the user over: the dialog just opens with the defaults next time
            LOGGER.warn("[CampaignSession] Could not save the session settings: {}", exception.getMessage());
        }
    }
}
