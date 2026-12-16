/*
 * Copyright (C) 2020-2026 The MegaMek Team. All Rights Reserved.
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
package mekhq.campaign;

import javax.swing.SwingUtilities;

import megamek.common.event.Subscribe;
import mekhq.MekHQ;
import mekhq.campaign.events.StoryFinishedEvent;
import mekhq.campaign.universe.commandGeneration.SupportCarrierReconciler;
import mekhq.campaign.universe.commandGeneration.SupportUnitGenerator;
import mekhq.gui.campaignOptions.optionChangeDialogs.SupportTeamsCampaignOptionsChangedConfirmationDialog;
import mekhq.session.SessionRole;

/**
 * Manages the timeline of a {@link Campaign}.
 */
public class CampaignController {
    private final MekHQ app;
    private final Campaign localCampaign;
    private SessionRole sessionRole = SessionRole.LOCAL;
    private final CampaignEventProcessor campaignEventProcessor;

    /**
     * Creates a new {@code CampaignController} for the given {@link Campaign}
     *
     * @param campaign The {@link Campaign} being used locally.
     */
    public CampaignController(MekHQ app, Campaign campaign) {
        this.app = app;
        localCampaign = campaign;
        campaignEventProcessor = new CampaignEventProcessor(campaign);
    }

    /**
     * Manually registers campaign-related event bus listeners.
     */
    public void activate() {
        MekHQ.registerHandler(campaignEventProcessor);
        MekHQ.registerHandler(this);

        // Person events raised while the save was parsed reached no subscriber, because handlers are only registered
        // here, after loading. One idempotent pass catches up anyone the events would have placed, and marks carriers
        // in campaigns saved before carriers were tracked.
        SupportCarrierReconciler.reconcileAll(localCampaign);
        // Support formations granted before grants drew icons were filed blank; draw them, support teams or not.
        SupportUnitGenerator.decorateGrantedSupportFormations(localCampaign);

        // A campaign that predates support teams has its staff on the roster and no Support Command, so the sweep
        // above found nothing to manage. Offer to organize them, once: declining switches the option off, which is
        // also how the player says "not in this campaign".
        if (SupportCarrierReconciler.hasStaffToOrganize(localCampaign)) {
            SwingUtilities.invokeLater(
                  () -> new SupportTeamsCampaignOptionsChangedConfirmationDialog(localCampaign, true));
        }
    }

    /**
     * Manually unregister campaign-related event bus listeners.
     */
    public void deactivate() {
        if (localCampaign.getStoryArc() != null) {
            MekHQ.unregisterHandler(localCampaign.getStoryArc());
        }
        MekHQ.unregisterHandler(campaignEventProcessor);
        MekHQ.unregisterHandler(this);
        CampaignNewDayManager newDayManager = localCampaign.getNewDayManager();
        if (newDayManager != null) {
            MekHQ.unregisterHandler(newDayManager);
        }
    }

    /**
     * Gets the local {@link Campaign}.
     *
     * @return The local {@link Campaign}.
     */
    public Campaign getLocalCampaign() {
        return localCampaign;
    }

    /**
     * Gets the part this window plays in a campaign session.
     *
     * @return {@link SessionRole#LOCAL} outside a session, {@link SessionRole#HOST} for the GM hosting one, or
     *       {@link SessionRole#CLIENT} for a player looking at a view-only copy
     */
    public SessionRole getSessionRole() {
        return sessionRole;
    }

    /**
     * Sets the part this window plays in a campaign session. The role is always set explicitly: a player's copy has
     * the same campaign id as the GM's, so the id cannot tell the two apart.
     *
     * @param sessionRole the new role
     */
    public void setSessionRole(SessionRole sessionRole) {
        this.sessionRole = sessionRole;
    }

    /**
     * Advances the local {@link Campaign} to the next day.
     */
    public void advanceDay() {
        getLocalCampaign().newDay();
    }

    @Subscribe
    public void handle(StoryFinishedEvent event) {
        // do on a different thread, because restart will trigger event bus registrations which can
        // lead to ConcurrentModificationException if done on the event bus trigger thread
        SwingUtilities.invokeLater(app::restart);
    }

}
