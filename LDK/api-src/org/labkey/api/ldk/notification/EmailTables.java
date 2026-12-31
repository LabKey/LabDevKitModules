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
import org.labkey.api.util.DOM;
import org.labkey.api.util.DOM.Renderable;

import java.util.List;

import static org.labkey.api.util.DOM.Attribute.border;
import static org.labkey.api.util.DOM.Attribute.style;
import static org.labkey.api.util.DOM.TABLE;
import static org.labkey.api.util.DOM.TR;
import static org.labkey.api.util.DOM.at;

/** Tables for email bodies, which have no stylesheet and need inline styles. */
public final class EmailTables
{
    private EmailTables()
    {
    }

    public static @NotNull Renderable bordered(@NotNull List<String> headers, @NotNull List<Renderable> rows)
    {
        return TABLE(at(border, 1, style, "border-collapse: collapse;"),
            TR(at(style, "font-weight: bold;"), headers.stream().map(DOM::TD)),
            rows);
    }
}
