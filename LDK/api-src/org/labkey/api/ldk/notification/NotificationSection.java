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

import org.apache.commons.lang3.StringUtils;
import org.jetbrains.annotations.Nullable;
import org.labkey.api.data.Container;
import org.labkey.api.security.User;
import org.labkey.api.util.HtmlString;

public interface NotificationSection
{
    /**
     * @return The content as HTML that the implementer has already encoded, or null if this section implements {@link #getHtmlBody} instead
     * @deprecated Implement {@link #getHtmlBody}, building it with HtmlStringBuilder or DOM so that data values are encoded
     */
    @Deprecated
    @Nullable
    default String getMessage(Container c, User u)
    {
        return null;
    }

    /**
     * @return The HTML to add to the notification, or null if there is none
     */
    @Nullable
    default HtmlString getHtmlBody(Container c, User u)
    {
        String html = getMessage(c, u);
        return StringUtils.isEmpty(html) ? null : HtmlString.unsafe(html);
    }

    boolean isAvailable(Container c, User u);
}
