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

import java.io.ByteArrayOutputStream;
import java.io.OutputStreamWriter;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;

import mekhq.campaign.Campaign;

/**
 * Writes a campaign into memory as save data, ready to send to players as a campaign copy.
 */
public final class CampaignSnapshotWriter {
    private static final int INITIAL_BUFFER_BYTES = 4 * 1024 * 1024;

    private CampaignSnapshotWriter() {
        // Static helpers only
    }

    /**
     * Writes the campaign as save XML, the same data a normal save holds, with every unit design included so a
     * player's own unit files can never disagree with the GM's.
     *
     * <p>This reads the whole campaign, so it must run on the thread that owns it: the Swing thread in MekHQ. It
     * changes nothing in the campaign and writes nothing to disk.</p>
     *
     * @param campaign the campaign to copy
     *
     * @return the save XML as UTF-8 bytes, not yet zipped
     */
    public static byte[] writeUnzipped(Campaign campaign) {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream(INITIAL_BUFFER_BYTES);
        try (PrintWriter writer = new PrintWriter(new OutputStreamWriter(buffer, StandardCharsets.UTF_8))) {
            // "Bug report" mode embeds every unit design in the save
            campaign.writeToXML(writer, true);
        }
        return buffer.toByteArray();
    }
}
