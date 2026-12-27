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

import jakarta.activation.DataHandler;
import jakarta.mail.BodyPart;
import jakarta.mail.MessagingException;
import jakarta.mail.internet.MimeBodyPart;
import jakarta.mail.internet.MimeMessage;
import jakarta.mail.internet.MimeMultipart;
import jakarta.mail.util.ByteArrayDataSource;
import org.apache.commons.lang3.StringUtils;
import org.jetbrains.annotations.Nullable;
import org.junit.Test;
import org.labkey.api.data.Container;
import org.labkey.api.data.SimpleFilter;
import org.labkey.api.ldk.notification.AbstractNotification;
import org.labkey.api.ldk.notification.EmailTables;
import org.labkey.api.ldk.notification.Notification;
import org.labkey.api.ldk.notification.NotificationSection;
import org.labkey.api.module.ModuleLoader;
import org.labkey.api.query.FieldKey;
import org.labkey.api.security.User;
import org.labkey.api.security.permissions.AbstractContainerScopingTest;
import org.labkey.api.util.HtmlString;
import org.labkey.api.util.HtmlStringBuilder;
import org.labkey.api.util.MailHelper;
import org.labkey.ldk.LDKModule;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

public class NotificationBodyTestCase extends AbstractContainerScopingTest
{
    private static final String HOSTILE = "<script>alert(1)</script>";
    private static final String HOSTILE_ENCODED = "&lt;script&gt;alert(1)&lt;/script&gt;";
    private static final String LEGACY_HTML = "<p class='x'>A &amp; B & C " + HOSTILE + "</p>";
    // The last two characters are outside Latin-1
    private static final String TEXT = "Weight < 5 & <b>falling</b> \u6F22\u5B57";

    /** Implements neither body method; subclasses override only the ones under test. */
    private static class TestNotification implements Notification
    {
        @Override
        public String getName()
        {
            return "Notification Body Test";
        }

        @Override
        public String getCategory()
        {
            return "Test";
        }

        @Override
        public String getCronString()
        {
            return null;
        }

        @Override
        public String getScheduleDescription()
        {
            return "never";
        }

        @Override
        public String getDescription()
        {
            return "Test notification";
        }

        @Override
        public String getEmailSubject(Container c)
        {
            return "Test";
        }

        @Override
        public boolean isAvailable(Container c)
        {
            return true;
        }
    }

    private static class LegacyNotification extends TestNotification
    {
        private final String _html;

        private LegacyNotification(@Nullable String html)
        {
            _html = html;
        }

        @Override
        public String getMessageBodyHTML(Container c, User u)
        {
            return _html;
        }
    }

    private static class BodyNotification extends TestNotification
    {
        private final HtmlString _html;
        private final String _text;

        private BodyNotification(@Nullable HtmlString html, @Nullable String text)
        {
            _html = html;
            _text = text;
        }

        @Override
        public @Nullable HtmlString getHtmlBody(Container c, User u)
        {
            return _html;
        }

        @Override
        public @Nullable String getTextBody(Container c, User u)
        {
            return _text;
        }
    }

    private static class QueryCheckNotification extends AbstractNotification
    {
        // Every container has exactly one row for itself
        private static final String SCHEMA = "core";
        private static final String QUERY = "Containers";

        private QueryCheckNotification()
        {
            super(ModuleLoader.getInstance().getModule(LDKModule.class));
        }

        private String checkHtml(Container c, User u, String message)
        {
            HtmlStringBuilder msg = HtmlStringBuilder.of();
            genericQueryCheck(c, u, msg, SCHEMA, QUERY, message);
            return msg.toString();
        }

        private String checkHtml(Container c, User u, String message, SimpleFilter filter)
        {
            HtmlStringBuilder msg = HtmlStringBuilder.of();
            genericQueryCheck(c, u, msg, SCHEMA, QUERY, message, filter);
            return msg.toString();
        }

        private String checkLegacy(Container c, User u, String message)
        {
            StringBuilder msg = new StringBuilder();
            genericQueryCheck(c, u, msg, SCHEMA, QUERY, message);
            return msg.toString();
        }

        private String checkLegacy(Container c, User u, String message, SimpleFilter filter)
        {
            StringBuilder msg = new StringBuilder();
            genericQueryCheck(c, u, msg, SCHEMA, QUERY, message, filter);
            return msg.toString();
        }

        @Override
        public String getName()
        {
            return "Query Check Test";
        }

        @Override
        public String getCategory()
        {
            return "Test";
        }

        @Override
        public String getCronString()
        {
            return null;
        }

        @Override
        public String getScheduleDescription()
        {
            return "never";
        }

        @Override
        public String getDescription()
        {
            return "Test notification";
        }

        @Override
        public String getEmailSubject(Container c)
        {
            return "Test";
        }
    }

    private record Part(String type, String content) {}

    private static Part text(String content)
    {
        return new Part("text/plain", content);
    }

    private static Part html(String content)
    {
        return new Part("text/html", content);
    }

    private static HtmlString hostileHtml()
    {
        return HtmlStringBuilder.of().unsafeAppend("<b>").append(HOSTILE).unsafeAppend("</b>").getHtmlString();
    }

    private Container getContainer()
    {
        return getSharedContainer("Body");
    }

    private static List<Part> getParts(MimeMessage message) throws Exception
    {
        MimeMultipart multipart = (MimeMultipart) message.getContent();
        assertTrue(multipart.getContentType(), multipart.getContentType().startsWith("multipart/alternative"));

        List<Part> parts = new ArrayList<>();
        for (int i = 0; i < multipart.getCount(); i++)
        {
            BodyPart part = multipart.getBodyPart(i);
            // The part's own Content-Type header isn't set until the message is saved
            String type = StringUtils.substringBefore(part.getDataHandler().getContentType(), ";");
            parts.add(new Part(type, (String) part.getContent()));
        }
        return parts;
    }

    private static MimeMessage reparse(MimeMessage message) throws Exception
    {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        message.writeTo(out);
        return new MimeMessage(MailHelper.getSession(), new ByteArrayInputStream(out.toByteArray()));
    }

    @Test
    public void testCreateMessage() throws Exception
    {
        record Case(String description, Notification notification, List<Part> expected) {}

        String encoded = "<b>" + HOSTILE_ENCODED + "</b>";

        for (Case test : List.of(
            new Case("html", new BodyNotification(hostileHtml(), null), List.of(html(encoded))),
            new Case("html, empty text", new BodyNotification(hostileHtml(), ""), List.of(html(encoded))),
            new Case("legacy html", new LegacyNotification(LEGACY_HTML), List.of(html(LEGACY_HTML))),
            new Case("text", new BodyNotification(null, TEXT), List.of(text(TEXT))),
            new Case("text, empty html", new BodyNotification(HtmlString.EMPTY_STRING, TEXT), List.of(text(TEXT))),
            new Case("text and html", new BodyNotification(hostileHtml(), TEXT), List.of(text(TEXT), html(encoded)))))
        {
            MimeMessage message = test.notification().createMessage(getContainer(), getAdmin());
            assertNotNull(test.description(), message);
            assertEquals(test.description(), test.expected(), getParts(message));
            assertEquals(test.description() + ", reparsed", test.expected(), getParts(reparse(message)));
        }
    }

    @Test
    public void testNoMessage() throws Exception
    {
        record Case(String description, Notification notification) {}

        for (Case test : List.of(
            new Case("neither method implemented", new TestNotification()),
            new Case("null bodies", new BodyNotification(null, null)),
            new Case("empty bodies", new BodyNotification(HtmlString.EMPTY_STRING, "")),
            new Case("null legacy html", new LegacyNotification(null)),
            new Case("empty legacy html", new LegacyNotification(""))))
        {
            assertNull(test.description(), test.notification().createMessage(getContainer(), getAdmin()));
        }

        for (String empty : new String[]{null, ""})
            assertNull("Legacy html: " + empty, new LegacyNotification(empty).getHtmlBody(getContainer(), getAdmin()));
    }

    private static class TestSection implements NotificationSection
    {
        @Override
        public boolean isAvailable(Container c, User u)
        {
            return true;
        }
    }

    private static class LegacySection extends TestSection
    {
        private final String _message;

        private LegacySection(@Nullable String message)
        {
            _message = message;
        }

        @Override
        public String getMessage(Container c, User u)
        {
            return _message;
        }
    }

    @Test
    public void testNotificationSection()
    {
        record Case(String description, NotificationSection section, @Nullable String expected) {}

        NotificationSection htmlSection = new TestSection()
        {
            @Override
            public @Nullable HtmlString getHtmlBody(Container c, User u)
            {
                return hostileHtml();
            }
        };

        for (Case test : List.of(
            new Case("legacy", new LegacySection(LEGACY_HTML), LEGACY_HTML),
            new Case("null legacy", new LegacySection(null), null),
            new Case("empty legacy", new LegacySection(""), null),
            new Case("neither method implemented", new TestSection(), null),
            new Case("html", htmlSection, "<b>" + HOSTILE_ENCODED + "</b>")))
        {
            HtmlString body = test.section().getHtmlBody(getContainer(), getAdmin());
            assertEquals(test.description(), test.expected(), body == null ? null : body.toString());
        }
    }

    @Test
    public void testPreview() throws Exception
    {
        Container c = getContainer();
        NotificationServiceImpl service = NotificationServiceImpl.get();
        service.setUser(c, getAdmin(), getAdmin().getUserId());

        Notification withAttachment = new BodyNotification(hostileHtml(), TEXT + "\nline 2")
        {
            @Override
            public MimeMessage createMessage(Container c, User u) throws MessagingException
            {
                MimeMessage message = super.createMessage(c, u);
                assertNotNull(message);
                MimeBodyPart attachment = new MimeBodyPart();
                // '&' is legal in a MIME type
                attachment.setDataHandler(new DataHandler(new ByteArrayDataSource(new byte[]{1, 2, 3}, "application/x-a&b")));
                try
                {
                    ((MimeMultipart) message.getContent()).addBodyPart(attachment);
                }
                catch (IOException e)
                {
                    throw new MessagingException("Couldn't add attachment", e);
                }
                return message;
            }
        };

        HtmlString preview = service.getMessage(withAttachment, c);
        assertNotNull(preview);
        // Part order isn't checked: the preview reads the parts from a HashMap
        String html = preview.toString().replace("\r", "");
        for (String expected : List.of(
            "<b>" + HOSTILE_ENCODED + "</b>",
            "Weight &lt; 5 &amp; &lt;b&gt;falling&lt;/b&gt; \u6F22\u5B57<br>\nline 2",
            "Attached file. MIME ContentType: application/x-a&amp;b (not rendered here)"))
        {
            assertTrue("Expected " + expected + " in " + html, html.contains(expected));
        }

        HtmlString legacyPreview = service.getMessage(new LegacyNotification(LEGACY_HTML), c);
        assertNotNull(legacyPreview);
        assertTrue(legacyPreview.toString(), legacyPreview.toString().startsWith(LEGACY_HTML));

        assertNull(service.getMessage(new TestNotification(), c));
    }

    @Test
    public void testGenericQueryCheck()
    {
        record Case(String description, String actual, String expectedMessage) {}

        Container c = getContainer();
        User u = getAdmin();
        QueryCheckNotification notification = new QueryCheckNotification();
        SimpleFilter matching = new SimpleFilter(FieldKey.fromParts("Name"), c.getName());

        for (Case test : List.of(
            new Case("html", notification.checkHtml(c, u, HOSTILE), HOSTILE_ENCODED),
            new Case("html, filtered", notification.checkHtml(c, u, HOSTILE, matching), HOSTILE_ENCODED),
            new Case("legacy", notification.checkLegacy(c, u, HOSTILE), HOSTILE),
            new Case("legacy, filtered", notification.checkLegacy(c, u, HOSTILE, matching), HOSTILE)))
        {
            String regex = "<b>WARNING: There are \\d+ " + Pattern.quote(test.expectedMessage()) + "</b><br>\n" +
                "<p><a [^>]*>Click here to view them</a><br>\n\n<hr>\n\n";
            assertTrue(test.description() + ": " + test.actual(), test.actual().matches(regex));
        }

        SimpleFilter noMatch = new SimpleFilter(FieldKey.fromParts("Name"), "no such folder");
        assertEquals("", notification.checkHtml(c, u, HOSTILE, noMatch));
        assertEquals("", notification.checkLegacy(c, u, HOSTILE, noMatch));
    }

    private record CellCase(String description, String expected, String... values) {}

    @Test
    public void testAppendCells()
    {
        for (CellCase c : List.of(
            new CellCase("no values", ""),
            new CellCase("null", "<td></td>", (String) null),
            new CellCase("empty", "<td></td>", ""),
            new CellCase("markup", "<td>&lt;b&gt;Cats &amp; Dogs&lt;/b&gt;</td>", "<b>Cats & Dogs</b>"),
            new CellCase("already encoded", "<td>&amp;amp;</td>", "&amp;"),
            new CellCase("order", "<td>b</td><td></td><td>a</td><td></td><td>1,234</td>", "b", null, "a", "", "1,234")))
        {
            HtmlStringBuilder html = HtmlStringBuilder.unsafe("<tr>");
            assertSame(c.description(), html, EmailTables.appendCells(html, c.values()));
            assertEquals(c.description(), "<tr>" + c.expected(), html.toString());
        }
    }

    @Test
    public void testAppendCellsChaining()
    {
        HtmlStringBuilder html = HtmlStringBuilder.unsafe("<tr>");
        EmailTables.appendCells(html, "a", "b").append(HtmlString.unsafe("<td style='color:red;'>5%</td>"));
        EmailTables.appendCells(html, "c").unsafeAppend("</tr>");
        assertEquals("<tr><td>a</td><td>b</td><td style='color:red;'>5%</td><td>c</td></tr>", html.toString());
    }
}
