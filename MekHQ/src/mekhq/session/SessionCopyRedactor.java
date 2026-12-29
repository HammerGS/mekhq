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

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.EnumSet;
import java.util.Set;
import java.util.UUID;
import javax.xml.namespace.QName;
import javax.xml.stream.XMLEventFactory;
import javax.xml.stream.XMLEventReader;
import javax.xml.stream.XMLEventWriter;
import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLOutputFactory;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.events.Attribute;
import javax.xml.stream.events.StartElement;
import javax.xml.stream.events.XMLEvent;

import megamek.logging.MMLogger;
import mekhq.campaign.mission.contract.contractData.ObfuscatableIntel;
import mekhq.gui.enums.MHQTabType;

/**
 * Removes what the GM has hidden from the save XML of a campaign copy before it is sent to players.
 *
 * <p>This edits only the bytes of the copy. The GM's own campaign is never touched. Everything removed is an element
 * the campaign loader treats as optional, so the copy still loads; it just lacks the hidden details.</p>
 *
 * <ul>
 *     <li><b>Hidden people</b> keep their name, rank, role, status and unit. Their skills, attributes, abilities,
 *     injuries, traits, personality, loyalty, biography, awards and logs are removed.</li>
 *     <li><b>Hidden enemy forces</b>: each scenario's enemy force lists are removed, the opposing commander is
 *     removed from every contract, and every contract marks its opposition, threat and morale intel as unknown.
 *     MekHQ honours that mark only on contract market offers; an accepted contract still names its enemy faction
 *     and rating.</li>
 *     <li><b>A hidden Finances tab</b> removes the transactions, loans, assets and net worth history.</li>
 * </ul>
 */
public final class SessionCopyRedactor {
    private static final MMLogger LOGGER = MMLogger.create(SessionCopyRedactor.class);

    /** The parts of a person that a hidden person's copy leaves out. All are optional to the loader. */
    static final Set<String> PRIVATE_PERSON_PARTS = Set.of("skill", "atowAttributes", "advantages", "edge",
          "edgeAvailable", "implants", "injuries", "doctorId", "hits", "hitsPrior", "toughness", "xp",
          "totalXPEarnings", "connections", "wealth", "extraIncome", "fame", "unlucky", "bloodmark",
          "chaosCampaignReputation", "chaosCampaignCriminalRecord", "loyalty", "storedLoyalty", "biography",
          "personnelLog", "medicalLog", "patientLog", "scenarioLog", "assignmentLog", "performanceLog", "awards",
          "aggression", "aggressionDescriptionIndex", "ambition", "ambitionDescriptionIndex", "greed",
          "greedDescriptionIndex", "social", "socialDescriptionIndex", "personalityQuirk",
          "personalityQuirkDescriptionIndex", "reasoning", "reasoningDescriptionIndex", "personalityDescription",
          "personalityInterviewNotes", "storedAggression", "storedAmbition", "storedGreed",
          "storedGreedDescriptionIndex", "storedSocial", "storedPersonalityQuirk", "storedReasoning",
          "performanceExamScore", "chassisFamiliarity", "fatigue", "permanentFatigue");

    /** The parts of a scenario that name or describe the enemy. */
    static final Set<String> ENEMY_SCENARIO_PARTS = Set.of("botForce", "botForceStub", "specialScenarioEnemies",
          "survivalBonus", "effectiveOpForSkill", "effectiveOpForQuality");

    /** The parts of the finances that a hidden Finances tab leaves out. */
    static final Set<String> PRIVATE_FINANCE_PARTS = Set.of("transactions", "loans", "assets", "netWorthOverTime");

    private static final String PERSON = "person";
    private static final String SCENARIO = "scenario";
    private static final String CONTRACT = "contract";
    private static final String FINANCES = "finances";
    private static final String OPPOSING_COMMANDER = "opposingCommander";
    private static final String OBFUSCATED_INTEL = "obfuscatedIntel";
    private static final QName ID = new QName("id");

    private final SessionPrivacy privacy;
    private final boolean hideFinances;
    private final XMLEventFactory events = XMLEventFactory.newInstance();
    private final Deque<String> path = new ArrayDeque<>();
    private int hiddenPersonDepth = -1;
    private int contractDepth = -1;
    private boolean contractHasIntel;
    private int peopleRedacted;
    private int partsRemoved;

    private SessionCopyRedactor(SessionPrivacy privacy) {
        this.privacy = privacy;
        this.hideFinances = privacy.isTabHidden(MHQTabType.FINANCES);
    }

    /**
     * Returns the save XML with everything the GM has hidden left out.
     *
     * @param saveXml the campaign copy as save XML, not zipped
     * @param privacy what the GM has hidden
     *
     * @return the edited save XML, or the same array when nothing needs removing
     *
     * @throws XMLStreamException if the save XML cannot be read
     */
    public static byte[] redact(byte[] saveXml, SessionPrivacy privacy) throws XMLStreamException {
        boolean nothingToRemove = privacy.getHiddenPeople().isEmpty() && !privacy.isHideEnemyForces()
              && !privacy.isTabHidden(MHQTabType.FINANCES);
        if (nothingToRemove) {
            return saveXml;
        }
        return new SessionCopyRedactor(privacy).run(saveXml);
    }

    private byte[] run(byte[] saveXml) throws XMLStreamException {
        XMLInputFactory inputFactory = XMLInputFactory.newInstance();
        inputFactory.setProperty(XMLInputFactory.SUPPORT_DTD, false);
        inputFactory.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false);
        ByteArrayOutputStream output = new ByteArrayOutputStream(saveXml.length);
        XMLEventReader reader = inputFactory.createXMLEventReader(new ByteArrayInputStream(saveXml),
              StandardCharsets.UTF_8.name());
        XMLEventWriter writer = XMLOutputFactory.newInstance().createXMLEventWriter(output,
              StandardCharsets.UTF_8.name());
        try {
            while (reader.hasNext()) {
                XMLEvent event = reader.nextEvent();
                if (event.isStartElement()) {
                    handleStart(event.asStartElement(), reader, writer);
                } else if (event.isEndElement()) {
                    handleEnd(writer);
                    writer.add(event);
                    path.pop();
                } else {
                    writer.add(event);
                }
            }
            writer.flush();
        } finally {
            reader.close();
            writer.close();
        }
        LOGGER.info("[CampaignSession] Copy edited for players: {} hidden people, enemy forces {}, finances {}, {} "
                    + "parts removed", peopleRedacted, privacy.isHideEnemyForces() ? "hidden" : "shown",
              hideFinances ? "hidden" : "shown", partsRemoved);
        return output.toByteArray();
    }

    private void handleStart(StartElement start, XMLEventReader reader, XMLEventWriter writer)
          throws XMLStreamException {
        String name = start.getName().getLocalPart();
        String parent = path.peek();
        if (isRemoved(name, parent)) {
            skipElement(reader);
            partsRemoved++;
            return;
        }
        if (privacy.isHideEnemyForces() && (contractDepth == path.size()) && OBFUSCATED_INTEL.equals(name)) {
            String existing = reader.getElementText();
            writeIntel(writer, existing);
            return;
        }

        writer.add(start);
        path.push(name);
        if (PERSON.equals(name) && isHiddenPerson(start)) {
            hiddenPersonDepth = path.size();
            peopleRedacted++;
        } else if (CONTRACT.equals(name)) {
            contractDepth = path.size();
            contractHasIntel = false;
        }
    }

    private void handleEnd(XMLEventWriter writer) throws XMLStreamException {
        if (path.size() == hiddenPersonDepth) {
            hiddenPersonDepth = -1;
        } else if (path.size() == contractDepth) {
            if (privacy.isHideEnemyForces() && !contractHasIntel) {
                writeIntel(writer, "");
            }
            contractDepth = -1;
        }
    }

    private boolean isRemoved(String name, String parent) {
        boolean inHiddenPerson = (hiddenPersonDepth >= 0) && (path.size() == hiddenPersonDepth);
        if (inHiddenPerson && PRIVATE_PERSON_PARTS.contains(name)) {
            return true;
        }
        if (privacy.isHideEnemyForces()) {
            if (SCENARIO.equals(parent) && ENEMY_SCENARIO_PARTS.contains(name)) {
                return true;
            }
            if (OPPOSING_COMMANDER.equals(name)) {
                return true;
            }
        }
        return hideFinances && FINANCES.equals(parent) && PRIVATE_FINANCE_PARTS.contains(name);
    }

    private boolean isHiddenPerson(StartElement start) {
        Attribute idAttribute = start.getAttributeByName(ID);
        if (idAttribute == null) {
            return false;
        }
        try {
            return privacy.isPersonHidden(UUID.fromString(idAttribute.getValue().trim()));
        } catch (IllegalArgumentException notAnId) {
            return false;
        }
    }

    /**
     * Writes the contract's hidden-intel list with the opposition, threat and morale added to whatever it already
     * held.
     */
    private void writeIntel(XMLEventWriter writer, String existing) throws XMLStreamException {
        Set<ObfuscatableIntel> intel = EnumSet.of(ObfuscatableIntel.OPPOSITION, ObfuscatableIntel.THREAT,
              ObfuscatableIntel.MORALE);
        for (String entry : existing.split(",")) {
            for (ObfuscatableIntel value : ObfuscatableIntel.values()) {
                if (value.name().equals(entry.trim())) {
                    intel.add(value);
                }
            }
        }
        StringBuilder text = new StringBuilder();
        for (ObfuscatableIntel value : intel) {
            if (!text.isEmpty()) {
                text.append(',');
            }
            text.append(value.name());
        }
        writer.add(events.createStartElement("", "", OBFUSCATED_INTEL));
        writer.add(events.createCharacters(text.toString()));
        writer.add(events.createEndElement("", "", OBFUSCATED_INTEL));
        contractHasIntel = true;
    }

    /** Reads past the rest of an element whose start was just read, writing none of it. */
    private static void skipElement(XMLEventReader reader) throws XMLStreamException {
        int depth = 1;
        while ((depth > 0) && reader.hasNext()) {
            XMLEvent event = reader.nextEvent();
            if (event.isStartElement()) {
                depth++;
            } else if (event.isEndElement()) {
                depth--;
            }
        }
    }
}
