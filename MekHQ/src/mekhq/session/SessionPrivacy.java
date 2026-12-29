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

import java.io.PrintWriter;
import java.util.Collections;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

import megamek.logging.MMLogger;
import mekhq.gui.enums.MHQTabType;
import mekhq.utilities.MHQXMLUtility;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

/**
 * What the GM keeps from the players in a campaign session: the people whose details are hidden, whether enemy forces
 * are hidden, and which tabs players cannot open.
 *
 * <p>These are the GM's choices, saved with the campaign so they last between sessions. The copy sent to players
 * keeps this section too, so a player's window knows which tabs to leave out and which people to label as hidden.
 * The hidden details themselves are removed from that copy by {@link SessionCopyRedactor}.</p>
 */
public class SessionPrivacy {
    private static final MMLogger LOGGER = MMLogger.create(SessionPrivacy.class);

    /** The XML element this is saved under, directly inside the campaign. */
    public static final String XML_TAG = "sessionPrivacy";
    private static final String TAG_HIDE_ENEMY_FORCES = "hideEnemyForces";
    private static final String TAG_HIDDEN_TAB = "hiddenTab";
    private static final String TAG_HIDDEN_PERSON = "hiddenPerson";

    private final Set<UUID> hiddenPeople = new HashSet<>();
    private final Set<MHQTabType> hiddenTabs = EnumSet.noneOf(MHQTabType.class);
    private boolean hideEnemyForces;

    /**
     * @return a separate copy of these choices, safe to read on another thread while the GM changes the original
     */
    public SessionPrivacy copy() {
        SessionPrivacy copy = new SessionPrivacy();
        copy.hiddenPeople.addAll(hiddenPeople);
        copy.hiddenTabs.addAll(hiddenTabs);
        copy.hideEnemyForces = hideEnemyForces;
        return copy;
    }

    /**
     * @return {@code true} if the GM has hidden nothing, so there is nothing to save or remove
     */
    public boolean isEmpty() {
        return hiddenPeople.isEmpty() && hiddenTabs.isEmpty() && !hideEnemyForces;
    }

    /**
     * @param personId the person to check
     *
     * @return {@code true} if this person's details are kept from players
     */
    public boolean isPersonHidden(UUID personId) {
        return hiddenPeople.contains(personId);
    }

    /**
     * @param personId the person to hide or show
     * @param hidden   {@code true} to keep their details from players
     */
    public void setPersonHidden(UUID personId, boolean hidden) {
        if (hidden) {
            hiddenPeople.add(personId);
        } else {
            hiddenPeople.remove(personId);
        }
    }

    /**
     * @return the people whose details are kept from players, as a read-only view
     */
    public Set<UUID> getHiddenPeople() {
        return Collections.unmodifiableSet(hiddenPeople);
    }

    /**
     * @param tab the tab to check
     *
     * @return {@code true} if players cannot open this tab
     */
    public boolean isTabHidden(MHQTabType tab) {
        return hiddenTabs.contains(tab);
    }

    /**
     * @param tab    the tab to hide or show
     * @param hidden {@code true} to keep players out of it
     */
    public void setTabHidden(MHQTabType tab, boolean hidden) {
        if (hidden) {
            hiddenTabs.add(tab);
        } else {
            hiddenTabs.remove(tab);
        }
    }

    /**
     * @return {@code true} if enemy forces are kept from players
     */
    public boolean isHideEnemyForces() {
        return hideEnemyForces;
    }

    /**
     * @param hideEnemyForces {@code true} to keep enemy forces from players
     */
    public void setHideEnemyForces(boolean hideEnemyForces) {
        this.hideEnemyForces = hideEnemyForces;
    }

    /**
     * Writes these choices into a campaign save. Writes nothing when the GM has hidden nothing, so campaigns that never
     * use sessions keep their save unchanged.
     *
     * @param writer where the save is going
     * @param indent the current indent
     */
    public void writeToXML(PrintWriter writer, int indent) {
        if (isEmpty()) {
            return;
        }
        MHQXMLUtility.writeSimpleXMLOpenTag(writer, indent++, XML_TAG);
        if (hideEnemyForces) {
            MHQXMLUtility.writeSimpleXMLTag(writer, indent, TAG_HIDE_ENEMY_FORCES, true);
        }
        for (MHQTabType tab : hiddenTabs) {
            MHQXMLUtility.writeSimpleXMLTag(writer, indent, TAG_HIDDEN_TAB, tab.name());
        }
        for (UUID personId : hiddenPeople) {
            MHQXMLUtility.writeSimpleXMLTag(writer, indent, TAG_HIDDEN_PERSON, personId.toString());
        }
        MHQXMLUtility.writeSimpleXMLCloseTag(writer, --indent, XML_TAG);
    }

    /**
     * Reads these choices from a campaign save. An entry that cannot be read is skipped with a warning, so a damaged
     * entry never stops a campaign from loading.
     *
     * @param node the {@value #XML_TAG} element
     *
     * @return the choices that were read
     */
    public static SessionPrivacy generateInstanceFromXML(Node node) {
        SessionPrivacy privacy = new SessionPrivacy();
        NodeList children = node.getChildNodes();
        for (int i = 0; i < children.getLength(); i++) {
            Node child = children.item(i);
            String text = child.getTextContent().trim();
            try {
                switch (child.getNodeName()) {
                    case TAG_HIDE_ENEMY_FORCES -> privacy.hideEnemyForces = Boolean.parseBoolean(text);
                    case TAG_HIDDEN_TAB -> privacy.hiddenTabs.add(MHQTabType.valueOf(text));
                    case TAG_HIDDEN_PERSON -> privacy.hiddenPeople.add(UUID.fromString(text));
                    default -> {
                        // Whitespace between elements, or an entry from a newer version
                    }
                }
            } catch (IllegalArgumentException badEntry) {
                LOGGER.warn("[CampaignSession] Skipping unreadable {} entry '{}'", child.getNodeName(), text);
            }
        }
        return privacy;
    }
}
