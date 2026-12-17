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
import org.junit.Assert;
import org.junit.Test;
import org.labkey.api.portal.ProjectUrls;
import org.labkey.api.settings.AppProps;
import org.labkey.api.util.DOM;
import org.labkey.api.util.HtmlString;
import org.labkey.api.util.JunitUtil;
import org.labkey.api.util.LinkBuilder;
import org.labkey.api.util.PageFlowUtil;
import org.labkey.api.util.URLHelper;
import org.labkey.api.view.ActionURL;

/** Links for email bodies, which have no base URL to resolve a relative href against. */
public final class EmailLinks
{
    private EmailLinks()
    {
    }

    public static @NotNull String absolute(@NotNull URLHelper url)
    {
        return url.getURIString();
    }

    public static @NotNull HtmlString link(@NotNull String text, @NotNull URLHelper url)
    {
        return LinkBuilder.simpleLink(text, absolute(url)).getHtmlString();
    }

    public static @NotNull HtmlString link(@NotNull DOM.Renderable html, @NotNull URLHelper url)
    {
        return LinkBuilder.simpleLink(html).href(absolute(url)).getHtmlString();
    }

    public static class TestCase extends Assert
    {
        @Test
        public void testLinks()
        {
            ActionURL url = PageFlowUtil.urlProvider(ProjectUrls.class).getBeginURL(JunitUtil.getTestContainer()).addParameter("q", "a&b");
            String absolute = absolute(url);
            assertEquals(AppProps.getInstance().getBaseServerUrl() + url.getLocalURIString(), absolute);

            String expectedHref = "href=\"" + PageFlowUtil.filter(absolute) + "\"";
            String textLink = link("A & <B>", url).toString();
            assertTrue(textLink, textLink.contains(expectedHref));
            assertTrue(textLink, textLink.contains(">A &amp; &lt;B&gt;</a>"));
            assertFalse(textLink, textLink.contains("class="));

            String htmlLink = link(HtmlString.unsafe("a<br>b"), url).toString();
            assertTrue(htmlLink, htmlLink.contains(expectedHref));
            assertTrue(htmlLink, htmlLink.contains(">a<br>b</a>"));
        }
    }
}
