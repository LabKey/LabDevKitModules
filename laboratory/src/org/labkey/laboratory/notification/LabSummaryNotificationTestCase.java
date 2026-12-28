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
package org.labkey.laboratory.notification;

import jakarta.mail.internet.MimeMessage;
import org.junit.Test;
import org.labkey.api.data.Container;
import org.labkey.api.data.ContainerManager;
import org.labkey.api.data.PropertyManager;
import org.labkey.api.data.PropertyManager.WritablePropertyMap;
import org.labkey.api.data.WorkbookContainerType;
import org.labkey.api.files.FileContentService;
import org.labkey.api.ldk.notification.Notification;
import org.labkey.api.module.Module;
import org.labkey.api.module.ModuleLoader;
import org.labkey.api.security.permissions.AbstractContainerScopingTest;
import org.labkey.api.util.FileUtil;
import org.labkey.api.util.MailHelper;
import org.labkey.api.util.PageFlowUtil;
import org.labkey.laboratory.LaboratoryModule;

import java.io.File;
import java.nio.file.Files;
import java.util.List;
import java.util.regex.Pattern;

public class LabSummaryNotificationTestCase extends AbstractContainerScopingTest
{
    private static final String TABLE = "<table border=1 style='border-collapse: collapse;'>";
    private static final String HEADER_ROW = "<tr style='font-weight:bold;'><td>";

    private String getBody(Notification notification, Container c) throws Exception
    {
        MimeMessage message = notification.createMessage(c, getAdmin());
        assertNotNull(message);
        String body = MailHelper.getBodyParts(message).get("text/html");
        assertNotNull(body);
        return body;
    }

    private void createWorkbook(Container parent)
    {
        ContainerManager.createContainer(parent, null, "Test workbook", null, WorkbookContainerType.NAME, getAdmin());
    }

    private void assertContains(String body, String expected)
    {
        assertTrue("Expected " + expected + " in " + body, body.contains(expected));
    }

    @Test
    public void testBody() throws Exception
    {
        Module laboratory = ModuleLoader.getInstance().getModule(LaboratoryModule.class);
        Container parent = createContainer("Summary", laboratory);
        Container child = createChildContainer(parent, "Cats & Dogs");
        createWorkbook(child);

        Notification notification = new LabSummaryNotification(laboratory);
        String body = getBody(notification, parent);

        String start = Pattern.quote("This email contains a summary of data and file usage.  It was run on: ") +
            "\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}" +
            Pattern.quote(".<p></p><br><b>Workbook Summary:</b><br>" + TABLE + HEADER_ROW);
        assertTrue(body, Pattern.compile(start).matcher(body).lookingAt());

        for (String expected : List.of(
            HEADER_ROW + "Folder</td><td># of Workbooks</td><td>Previous Value</td><td>% Change</td></tr>",
            "</table><p></p><hr><br><b>Data Summary:</b><br>" + TABLE + HEADER_ROW + "Name</td><td># of Rows</td>",
            "</table><p></p><hr><br><b>File Usage:</b><br>" + TABLE + HEADER_ROW + "Folder Path</td><td>File Path</td>",
            "</table><br><hr>"))
        {
            assertContains(body, expected);
        }

        String childCell = "<tr><td>" + parent.getPath() + "/Cats &amp; Dogs</td>";
        assertContains(body, "<tr><td>" + parent.getPath() + "</td><td>0</td><td></td><td></td></tr>");
        assertContains(body, childCell + "<td>1</td><td></td><td></td></tr>");
        assertFalse(body, body.contains("Cats & Dogs"));
        assertFalse(body, body.contains("&amp;amp;"));
        assertFalse(body, body.contains("&lt;"));

        // The first run saved its counts, so the next one reports a change
        createWorkbook(child);
        assertContains(getBody(notification, parent), childCell + "<td>2</td><td>1</td><td style='background-color:yellow;'>100%</td></tr>");
    }

    @Test
    public void testFileUsageRow() throws Exception
    {
        Module laboratory = ModuleLoader.getInstance().getModule(LaboratoryModule.class);
        Container c = createContainer("Cats & Dogs", laboratory);
        Notification notification = new LabSummaryNotification(laboratory);

        File root = FileContentService.get().getFileRoot(c);
        assertNotNull(root);
        try
        {
            // An interrupted run can leave files behind
            FileUtil.deleteDir(root);
            FileUtil.createDirectories(root.toPath());
            Files.writeString(FileUtil.appendName(root, "first.txt").toPath(), "0123456789");

            String pathCells = "<tr><td>" + c.getPath().replace("&", "&amp;") + "</td><td>" + PageFlowUtil.filter(root.getPath()) + "</td>";
            assertContains(getBody(notification, c), pathCells + "<td>10 bytes</td><td></td><td></td><td>1</td><td></td><td></td></tr>");

            Files.writeString(FileUtil.appendName(root, "second.txt").toPath(), "01234");
            assertContains(getBody(notification, c), pathCells +
                "<td>15 bytes</td><td>10 bytes</td><td style='background-color:yellow;'>50%</td>" +
                "<td>2</td><td>1</td><td style='background-color:yellow;'>100%</td></tr>");
        }
        finally
        {
            FileUtil.deleteDir(root);
        }
    }

    @Test
    public void testUnreadableFileRoot() throws Exception
    {
        Module laboratory = ModuleLoader.getInstance().getModule(LaboratoryModule.class);
        Container c = createContainer("Unreadable File Root", laboratory);
        Notification notification = new LabSummaryNotification(laboratory);

        File root = FileContentService.get().getFileRoot(c);
        assertNotNull(root);
        try
        {
            // An interrupted run can leave files behind
            FileUtil.deleteDir(root);
            FileUtil.createDirectories(root.toPath());
            Files.writeString(FileUtil.appendName(root, "first.txt").toPath(), "0123456789");

            String pathCells = "<tr><td>" + c.getPath() + "</td><td>" + PageFlowUtil.filter(root.getPath()) + "</td>";
            assertContains(getBody(notification, c), pathCells + "<td>10 bytes</td><td></td><td></td><td>1</td><td></td><td></td></tr>");

            // Values are saved at most once a day, so backdate the save to have the next run replace them
            WritablePropertyMap saved = PropertyManager.getWritableProperties(c, LabSummaryNotification.PROP_CATEGORY, false);
            saved.put(LabSummaryNotification.lastSave, "0");
            saved.save();

            // The size of a root that isn't a directory can't be read
            FileUtil.deleteDir(root);
            Files.writeString(root.toPath(), "not a directory");
            assertContains(getBody(notification, c), pathCells + "<td></td><td>10 bytes</td><td></td><td></td><td>1</td><td></td></tr>");

            // The next run has no previous values to compare with
            assertContains(getBody(notification, c), pathCells + "<td></td><td></td><td></td><td></td><td></td><td></td></tr>");
        }
        finally
        {
            FileUtil.deleteDir(root);
        }
    }
}
