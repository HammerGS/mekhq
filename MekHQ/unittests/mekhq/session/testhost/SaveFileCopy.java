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

import java.io.BufferedInputStream;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.GZIPInputStream;
import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamReader;
import javax.xml.transform.TransformerException;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.dom.DOMResult;
import javax.xml.transform.stax.StAXSource;

import mekhq.session.SessionCodec;
import mekhq.session.SessionCopyRedactor;
import mekhq.session.SessionPrivacy;
import org.w3c.dom.Document;

/**
 * A campaign save read from disk and made ready to send to players, without loading it as a campaign. What the GM hid
 * with Player Privacy is removed, the same as when MekHQ hosts it.
 *
 * @param campaignName the campaign's name
 * @param campaignDate the campaign's date, as ISO text
 * @param zippedSave   the gzipped copy for players
 */
record SaveFileCopy(String campaignName, String campaignDate, byte[] zippedSave) {
    private static final int GZIP_FIRST_BYTE = 0x1f;
    // <campaign>, then <info> or <sessionPrivacy>, then the name and date inside <info>
    private static final int SECTION_DEPTH = 2;
    private static final int INFO_ENTRY_DEPTH = 3;

    /**
     * @param saveFile a {@code .cpnx} or {@code .cpnx.gz} campaign save
     *
     * @return the copy to send to players
     *
     * @throws IOException if the file cannot be read, is not a campaign save, or its hidden parts cannot be removed
     */
    static SaveFileCopy read(Path saveFile) throws IOException {
        byte[] saveXml = readUnzipped(saveFile);
        try {
            return fromXml(saveXml);
        } catch (XMLStreamException | TransformerException exception) {
            // Never send a copy that may still hold what the GM hid
            throw new IOException("Cannot read " + saveFile + " as a campaign save", exception);
        }
    }

    private static byte[] readUnzipped(Path saveFile) throws IOException {
        try (InputStream file = new BufferedInputStream(Files.newInputStream(saveFile))) {
            file.mark(1);
            boolean isZipped = file.read() == GZIP_FIRST_BYTE;
            file.reset();
            if (!isZipped) {
                return file.readAllBytes();
            }
            try (InputStream unzipped = new GZIPInputStream(file)) {
                return unzipped.readAllBytes();
            }
        }
    }

    private static SaveFileCopy fromXml(byte[] saveXml) throws XMLStreamException, TransformerException, IOException {
        XMLInputFactory factory = XMLInputFactory.newInstance();
        factory.setProperty(XMLInputFactory.SUPPORT_DTD, false);
        factory.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false);
        XMLStreamReader reader = factory.createXMLStreamReader(new ByteArrayInputStream(saveXml));

        String name = "";
        String date = "";
        String section = "";
        SessionPrivacy privacy = new SessionPrivacy();
        int depth = 0;
        while (reader.hasNext()) {
            int event = reader.next();
            if (event == XMLStreamConstants.END_ELEMENT) {
                depth--;
                continue;
            }
            if (event != XMLStreamConstants.START_ELEMENT) {
                continue;
            }
            depth++;
            String tag = reader.getLocalName();
            if ((depth == 1) && !"campaign".equals(tag)) {
                throw new IOException("Not a campaign save: it starts with <" + tag + ">");
            }
            if (depth == SECTION_DEPTH) {
                section = tag;
                if (SessionPrivacy.XML_TAG.equals(tag)) {
                    privacy = readPrivacy(reader);
                    depth--;
                }
            } else if ((depth == INFO_ENTRY_DEPTH) && "info".equals(section)) {
                if ("name".equals(tag)) {
                    name = reader.getElementText();
                    depth--;
                } else if ("calendar".equals(tag)) {
                    date = reader.getElementText();
                    depth--;
                }
            }
        }
        reader.close();
        return new SaveFileCopy(name, date, SessionCodec.gzip(SessionCopyRedactor.redact(saveXml, privacy)));
    }

    /** Reads the privacy section. The reader is left at that section's end. */
    private static SessionPrivacy readPrivacy(XMLStreamReader reader) throws TransformerException {
        DOMResult result = new DOMResult();
        TransformerFactory.newInstance().newTransformer().transform(new StAXSource(reader), result);
        return SessionPrivacy.generateInstanceFromXML(((Document) result.getNode()).getDocumentElement());
    }
}
