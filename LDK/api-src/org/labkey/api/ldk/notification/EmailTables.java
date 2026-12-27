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
package org.labkey.api.ldk.notification;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.labkey.api.util.HtmlStringBuilder;

/** Table markup for email bodies. */
public final class EmailTables
{
    private EmailTables()
    {
    }

    /** Appends one encoded cell per value; null gives an empty cell. */
    public static @NotNull HtmlStringBuilder appendCells(@NotNull HtmlStringBuilder html, @Nullable String... values)
    {
        for (String value : values)
            html.unsafeAppend("<td>").append(value).unsafeAppend("</td>");

        return html;
    }
}
