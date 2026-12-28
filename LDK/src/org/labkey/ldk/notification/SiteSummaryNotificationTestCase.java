/*
 * Copyright (c) 2026 LabKey Corporation
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package org.labkey.ldk.notification;

import jakarta.mail.internet.MimeMessage;
import org.json.JSONObject;
import org.junit.Test;
import org.labkey.api.data.Container;
import org.labkey.api.data.PropertyManager;
import org.labkey.api.data.PropertyManager.WritablePropertyMap;
import org.labkey.api.files.FileContentService;
import org.labkey.api.ldk.LDKService;
import org.labkey.api.ldk.notification.NotificationSection;
import org.labkey.api.security.User;
import org.labkey.api.security.permissions.AbstractContainerScopingTest;
import org.labkey.api.study.Study;
import org.labkey.api.study.StudyService;
import org.labkey.api.study.TimepointType;
import org.labkey.api.test.TestTimeout;
import org.labkey.api.util.FileUtil;
import org.labkey.api.util.HtmlString;
import org.labkey.api.util.HtmlStringBuilder;
import org.labkey.api.util.MailHelper;
import org.labkey.api.util.PageFlowUtil;

import java.io.File;
import java.nio.file.Files;
import java.util.List;

// The report counts the rows of every study, list and assay on the server
@TestTimeout(300)
public class SiteSummaryNotificationTestCase extends AbstractContainerScopingTest
{
    private static final String TABLE = "<table border=1 style='border-collapse: collapse;'><tr style='font-weight:bold;'><td>";

    // A row of the login, table, study, list (five cells) or assay (seven) summary. File root rows have eight cells, so they don't match.
    private static final String SERVER_ROW = "<tr>(<td[^>]*>[^<]*</td>){5}((<td[^>]*>[^<]*</td>){2})?</tr>";

    // Sections can't be unregistered, so these are singletons that are available only while the test runs
    private static final TestSection HTML_SECTION = new TestSection()
    {
        @Override
        public HtmlString getHtmlBody(Container c, User u)
        {
            return HtmlStringBuilder.unsafe("<i>").append("Section <1> & more").unsafeAppend("</i>").getHtmlString();
        }
    };
    private static final TestSection LEGACY_SECTION = new TestSection()
    {
        @Override
        public String getMessage(Container c, User u)
        {
            return "<u>Legacy &amp; encoded</u>";
        }
    };
    private static final TestSection EMPTY_SECTION = new TestSection();

    private static class TestSection implements NotificationSection
    {
        private static volatile Container _container;

        @Override
        public boolean isAvailable(Container c, User u)
        {
            return c.equals(_container);
        }
    }

    private String getBody(Container c) throws Exception
    {
        MimeMessage message = new SiteSummaryNotification().createMessage(c, getAdmin());
        assertNotNull(message);
        String body = MailHelper.getBodyParts(message).get("text/html");
        assertNotNull(body);
        return body;
    }

    @Test
    public void testBody() throws Exception
    {
        // The report saves its counts in the container it runs in, so the site's own baseline in the root is untouched
        Container parent = createContainer("Site Summary");
        Container child = createChildContainer(parent, "Cats & Dogs");
        String encodedPath = parent.getPath() + "/Cats &amp; Dogs";

        StudyService.get().createStudy(child, getAdmin(), null, TimepointType.VISIT, false);
        Study study = StudyService.get().getStudy(child);
        assertNotNull(study);
        assertNull(study.getLabel());

        // A saved count that differs from the current one produces an alert
        WritablePropertyMap saved = PropertyManager.getWritableProperties(parent, "ldk.SiteSummaryNotification", true);
        saved.put("fileRootCounts", new JSONObject().put(child.getPath(), 4).toString());
        saved.put("studySize", new JSONObject().put(study.getEntityId(), 4).toString());
        saved.save();

        File root = FileContentService.get().getFileRoot(child);
        assertNotNull(root);
        FileUtil.createDirectories(root.toPath());

        // The size of a root that isn't a directory can't be read
        Container unreadable = createChildContainer(parent, "Unreadable");
        File unreadableRoot = FileContentService.get().getFileRoot(unreadable);
        assertNotNull(unreadableRoot);
        FileUtil.deleteDir(unreadableRoot);
        FileUtil.createDirectories(unreadableRoot.getParentFile().toPath());
        Files.writeString(unreadableRoot.toPath(), "not a directory");

        for (NotificationSection section : List.of(HTML_SECTION, LEGACY_SECTION, EMPTY_SECTION))
            LDKService.get().registerSiteSummaryNotification(section);
        TestSection._container = parent;
        String body;
        try
        {
            body = getBody(parent);
        }
        finally
        {
            TestSection._container = null;
            FileUtil.deleteDir(root);
            FileUtil.deleteDir(unreadableRoot);
        }

        assertTrue(body, body.startsWith("This email contains a series of alerts designed for site admins.  It was run on: "));

        for (String expected : List.of(
            "<p><b>The following alerts were generated:</b><p>",
            "The total number of files under the root for the container: " + encodedPath + " has changed signficiantly since the last run on never<br>",
            "<hr><br>The following items are designed to give a summary of recent site usage:<br><br>",
            "<b>Other Misc Statistics:</b><br><br>Pipeline jobs created/modified in the past 24 hours: 0<br><hr>",
            "<br><b>The top 20 largest tables, by row count:</b><br><br>" + TABLE + "Schema</td><td>Table</td>",
            "</table><br>Size of LabKey DB: ",
            "The number of rows in the study  has changed signficiantly since the last run on never<br>",
            "<br><b>Study Summary:</b><br><br>" + TABLE + "Study Name</td><td>Container Path</td>",
            "<tr><td></td><td>" + encodedPath + "</td><td>0</td><td>4</td><td style='background-color:yellow;'>-100%</td></tr>",
            "<br><b>Assay Summary:</b><br><br>" + TABLE + "Provider</td><td>Protocol</td>",
            "<br><b>Lists Summary:</b><br><br>Total # of Lists: ",
            "<br><b>File Root Sizes:</b><br><br>" + TABLE + "Folder Path</td><td>File Path</td>",
            "<tr><td>" + encodedPath + "</td><td>",
            "<td>0</td><td>4</td><td style='background-color:yellow;'>-100%</td></tr>",
            "<tr><td>" + unreadable.getPath() + "</td><td>" + PageFlowUtil.filter(unreadableRoot.getPath()) + "</td><td></td><td></td><td></td><td></td><td></td><td></td></tr>",
            "<i>Section &lt;1&gt; &amp; more</i>",
            "<u>Legacy &amp; encoded</u>"))
        {
            assertTrue("Expected " + expected + " in " + body, body.contains(expected));
        }

        assertFalse(body, body.contains("Cats & Dogs"));
        // Names elsewhere on the server can legitimately contain "&amp;" or "<b>", so drop their rows and everything after the file roots
        int end = body.indexOf("</table><br><hr>", body.indexOf("<b>File Root Sizes:</b>"));
        assertTrue(body, end > 0);
        String controlled = body.substring(0, end).replaceAll(SERVER_ROW, "");
        assertFalse(controlled, controlled.contains("&amp;amp;"));
        // Encoded markup would mean that a constant fragment was appended as data
        for (String tag : List.of("td", "/td", "tr", "br", "b", "p", "hr", "table"))
            assertFalse("Encoded <" + tag + "> in " + controlled, controlled.contains("&lt;" + tag + "&gt;"));
    }
}
