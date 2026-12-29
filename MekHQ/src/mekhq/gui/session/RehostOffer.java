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

package mekhq.gui.session;

import static mekhq.utilities.MHQInternationalization.getFormattedTextAt;
import static mekhq.utilities.MHQInternationalization.getTextAt;

import java.io.File;
import java.io.FilenameFilter;
import java.util.concurrent.ExecutionException;
import java.util.function.BiConsumer;
import javax.swing.JFrame;
import javax.swing.JOptionPane;
import javax.swing.SwingUtilities;
import javax.swing.SwingWorker;

import jakarta.annotation.Nullable;
import megamek.logging.MMLogger;
import mekhq.MekHQ;
import mekhq.Utilities;
import mekhq.gui.CampaignGUI;
import mekhq.gui.panels.StartupScreenPanel;
import mekhq.session.SessionPreferences;
import mekhq.session.SessionPreferences.Rehost;

/**
 * Offers to host a campaign again when MekHQ closed while it was being hosted. The start screen asks; a yes loads the
 * campaign's newest save and then starts hosting it with the settings used last time.
 */
public final class RehostOffer {
    private static final MMLogger LOGGER = MMLogger.create(RehostOffer.class);
    private static final String RESOURCE_BUNDLE = "mekhq.resources.CampaignSession";

    private RehostOffer() {}

    /**
     * Asks on the start screen whether to host the last session again, if MekHQ closed while hosting one.
     *
     * @param frame           the start screen
     * @param loadAndHostThen loads the chosen save; it must call {@link #hostAgain} once the campaign is open
     */
    public static void offer(JFrame frame, BiConsumer<File, Rehost> loadAndHostThen) {
        if (!MekHQ.getMHQOptions().getAllowMultiplayer()) {
            return;
        }
        Rehost rehost = SessionPreferences.loadRehost();
        if (rehost == null) {
            return;
        }
        final String campaignsDirectory = MekHQ.getCampaignsDirectory().getValue();
        FilenameFilter thisCampaign = (dir, name) -> StartupScreenPanel.saveFilter.accept(dir, name)
              && name.startsWith(rehost.campaignName());
        new SwingWorker<File, Void>() {
            @Override
            protected File doInBackground() {
                return Utilities.lastFileModified(campaignsDirectory, thisCampaign);
            }

            @Override
            protected void done() {
                File save = null;
                try {
                    save = get();
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                } catch (ExecutionException exception) {
                    LOGGER.error(exception, "[CampaignSession] Could not look for the saves of {}",
                          rehost.campaignName());
                }
                ask(frame, rehost, save, loadAndHostThen);
            }
        }.execute();
    }

    private static void ask(JFrame frame, Rehost rehost, @Nullable File save,
          BiConsumer<File, Rehost> loadAndHostThen) {
        if (save == null) {
            LOGGER.info("[CampaignSession] Last session was {}, but no save of it was found; not offering to host",
                  rehost.campaignName());
            return;
        }
        String question = getFormattedTextAt(RESOURCE_BUNDLE, "rehost.question", rehost.campaignName(),
              save.getName());
        int answer = JOptionPane.showConfirmDialog(frame, question, getTextAt(RESOURCE_BUNDLE, "rehost.title"),
              JOptionPane.YES_NO_OPTION, JOptionPane.QUESTION_MESSAGE);
        if (answer == JOptionPane.YES_OPTION) {
            LOGGER.info("[CampaignSession] Hosting {} again from {}", rehost.campaignName(), save);
            loadAndHostThen.accept(save, rehost);
        } else {
            // Asked once: a no means the GM is done with that session
            LOGGER.info("[CampaignSession] The GM chose not to host {} again", rehost.campaignName());
            SessionPreferences.clearRehost();
        }
    }

    /**
     * Starts hosting the campaign that was just opened. With no password last time it starts at once; otherwise the
     * Host dialog opens filled in, because the password is never stored.
     *
     * @param app    MekHQ, with the campaign now open
     * @param rehost what was hosted last time
     */
    public static void hostAgain(MekHQ app, Rehost rehost) {
        SwingUtilities.invokeLater(() -> {
            CampaignGUI gui = app.getCampaigngui();
            if (gui == null) {
                LOGGER.warn("[CampaignSession] No campaign window to host {} from", rehost.campaignName());
                return;
            }
            HostSessionDialog dialog = new HostSessionDialog(gui.getFrame(), app.getCampaign(),
                  gui.getSessionManager());
            if (rehost.hadPassword()) {
                LOGGER.info("[CampaignSession] Last session had a password; opening the Host dialog to type it");
                dialog.setVisible(true);
            } else if (!dialog.startNow()) {
                // Could not start (for example the port is busy): let the GM change the settings
                dialog.setVisible(true);
            }
        });
    }
}
