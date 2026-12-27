/*
 * Copyright (c) 2015-2026 LabKey Corporation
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
package org.labkey.api.ldk.notification;

import jakarta.mail.MessagingException;
import jakarta.mail.internet.MimeBodyPart;
import jakarta.mail.internet.MimeMessage;
import jakarta.mail.internet.MimeMultipart;
import org.apache.commons.lang3.StringUtils;
import org.jetbrains.annotations.Nullable;
import org.labkey.api.data.Container;
import org.labkey.api.security.User;
import org.labkey.api.util.HtmlString;
import org.labkey.api.util.MailHelper;

public interface Notification
{
    /**
     * @return The display name used to identify this notification
     */
    String getName();

    /**
     * @return An arbitrary string used to group notifications in the management UI
     */
    String getCategory();

    /**
     * A string representing the schedule of this notification, similar to cron, that will be passed to
     * Quartz for scheduling.  See Quartz docs for more detail.  Note: if NULL is returned, this notification
     * will not be scheduled, but could be run on demand.
     */
    String getCronString();

    /**
     * @return The string describing the scheduled intervals.  This is solely used for display purposes, because it is difficult to translate the a list of ScheduledFuture object into english.
     * This string should make sense in the context of the text: 'Schedule : ' + {description here}
     */
    String getScheduleDescription();

    /**
     * @return The body as HTML that the implementer has already encoded, or null if this notification implements {@link #getHtmlBody} instead
     * @deprecated Implement {@link #getHtmlBody}, building it with HtmlStringBuilder or DOM so that data values are encoded
     */
    @Deprecated
    @Nullable
    default String getMessageBodyHTML(Container c, User u)
    {
        return null;
    }

    /**
     * @return The HTML body of the email message, or null if there is none
     */
    @Nullable
    default HtmlString getHtmlBody(Container c, User u)
    {
        String html = getMessageBodyHTML(c, u);
        return StringUtils.isEmpty(html) ? null : HtmlString.unsafe(html);
    }

    /**
     * @return The plain-text body of the email message, sent verbatim, or null if there is none
     */
    @Nullable
    default String getTextBody(Container c, User u)
    {
        return null;
    }

    /**
     * @return The full body of the email message to be sent.  If null is returned, no email will be sent. Recipient list,
     * sender, and subject will be populated separately. By default, contains whichever of {@link #getTextBody} and
     * {@link #getHtmlBody} are non-empty.
     */
    @Nullable
    default MimeMessage createMessage(Container c, User u) throws MessagingException
    {
        String text = getTextBody(c, u);
        HtmlString html = getHtmlBody(c, u);
        boolean hasText = !StringUtils.isEmpty(text);
        boolean hasHtml = !HtmlString.isEmpty(html);
        if (!hasText && !hasHtml)
        {
            return null;
        }

        MailHelper.MultipartMessage message = MailHelper.createMultipartMessage();
        // Mail clients display the last alternative they support, so text goes first
        if (hasText)
        {
            // MultipartMessage.setTextContent() sets no charset, which corrupts non-ASCII text
            MimeBodyPart textPart = new MimeBodyPart();
            textPart.setText(text, "UTF-8");
            message.setContent(new MimeMultipart("alternative", textPart));
        }
        if (hasHtml)
        {
            message.setEncodedHtmlContent(html.toString());
        }
        return message;
    }

    /**
     * @return The string description of this notification that appears in the UI
     */
    String getDescription();

    /**
     * @return The email subject line
     * @param c The current container
     */
    String getEmailSubject(Container c);

    /**
     * @return True if this notification is allowable in the passed container.
     * Typically this would test whether the owning module is active; however, this could
     * also include other others such as the presence of a study or other resource
     */
    boolean isAvailable(Container c);
}
