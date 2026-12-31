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

import org.apache.logging.log4j.Logger;
import org.jetbrains.annotations.Nullable;
import org.labkey.api.data.Container;
import org.labkey.api.data.SimpleFilter;
import org.labkey.api.data.TableInfo;
import org.labkey.api.data.TableSelector;
import org.labkey.api.module.Module;
import org.labkey.api.query.QueryService;
import org.labkey.api.query.QueryUrls;
import org.labkey.api.query.UserSchema;
import org.labkey.api.security.User;
import org.labkey.api.settings.LookAndFeelProperties;
import org.labkey.api.util.HtmlString;
import org.labkey.api.util.HtmlStringBuilder;
import org.labkey.api.util.PageFlowUtil;
import org.labkey.api.util.logging.LogHelper;
import org.labkey.api.view.ActionURL;

import java.text.DateFormat;
import java.text.SimpleDateFormat;

abstract public class AbstractNotification implements Notification
{
    private final Module _owner;

    protected final static Logger log = LogHelper.getLogger(AbstractNotification.class, "LDK notification errors");
    protected final static SimpleDateFormat _timeFormat = new SimpleDateFormat("kk:mm");
    protected final static QueryUrls _queryUrls = PageFlowUtil.urlProvider(QueryUrls.class);

    public AbstractNotification(Module owner)
    {
        _owner = owner;
    }

    @Override
    public boolean isAvailable(Container c)
    {
        return c.getActiveModules().contains(_owner);
    }

    protected ActionURL getExecuteQueryUrl(Container c, String schemaName, String queryName, @Nullable String viewName)
    {
        return getExecuteQueryUrl(c, schemaName, queryName, viewName, null);
    }

    /** Relative URL: emailed links must go through {@link EmailLinks} to become absolute. */
    protected ActionURL getExecuteQueryUrl(Container c, String schemaName, String queryName, @Nullable String viewName, @Nullable SimpleFilter filter)
    {
        ActionURL url = _queryUrls.urlExecuteQuery(c, schemaName, queryName);

        if (viewName != null)
            url.addParameter("query.viewName", viewName);

        if (filter != null)
            filter.applyToURL(url, "query");

        return url;
    }

    public DateFormat getDateFormat(Container c)
    {
        return new SimpleDateFormat(LookAndFeelProperties.getInstance(c).getDefaultDateFormat());
    }

    public DateFormat getDateTimeFormat(Container c)
    {
        return new SimpleDateFormat(LookAndFeelProperties.getInstance(c).getDefaultDateTimeFormat());
    }

    public Module getOwnerModule()
    {
        return _owner;
    }

    /** @deprecated Pass an HtmlStringBuilder, which encodes the message */
    @Deprecated
    protected void genericQueryCheck(Container c, User u, StringBuilder msg, String schemaName, String queryName, String message)
    {
        genericQueryCheck(c, u, msg, schemaName, queryName, message, null);
    }

    /** @deprecated Pass an HtmlStringBuilder, which encodes the message */
    @Deprecated
    protected void genericQueryCheck(Container c, User u, StringBuilder msg, String schemaName, String queryName, String message, @Nullable SimpleFilter filter)
    {
        HtmlStringBuilder html = HtmlStringBuilder.of();
        appendQueryCheck(c, u, html, schemaName, queryName, HtmlString.unsafe(message), filter);
        msg.append(html);
    }

    protected void genericQueryCheck(Container c, User u, HtmlStringBuilder msg, String schemaName, String queryName, String message)
    {
        genericQueryCheck(c, u, msg, schemaName, queryName, message, null);
    }

    protected void genericQueryCheck(Container c, User u, HtmlStringBuilder msg, String schemaName, String queryName, String message, @Nullable SimpleFilter filter)
    {
        appendQueryCheck(c, u, msg, schemaName, queryName, HtmlString.of(message), filter);
    }

    private void appendQueryCheck(Container c, User u, HtmlStringBuilder msg, String schemaName, String queryName, HtmlString message, @Nullable SimpleFilter filter)
    {
        TableInfo ti = getTableInfo(u, c, schemaName, queryName);

        TableSelector ts = new TableSelector(ti, filter, null);
        long count = ts.getRowCount();
        if (count > 0)
        {
            msg.unsafeAppend("<b>WARNING: There are ").append(count).append(" ").append(message).unsafeAppend("</b><br>\n");
            msg.unsafeAppend("<p>").append(EmailLinks.link("Click here to view them", getExecuteQueryUrl(c, schemaName, queryName, null, filter))).unsafeAppend("<br>\n\n");
            msg.unsafeAppend("<hr>\n\n");
        }
    }

    protected TableInfo getTableInfo(User u, Container c, String schemaName, String queryName)
    {
        UserSchema us = QueryService.get().getUserSchema(u, c, schemaName);
        if (us == null)
        {
            throw new IllegalStateException("Missing user schema: " + schemaName);
        }

        TableInfo ti = us.getTable(queryName);
        if (ti == null)
        {
            throw new IllegalStateException("Missing table: " + schemaName + "." + queryName);
        }

        return ti;
    }
}
