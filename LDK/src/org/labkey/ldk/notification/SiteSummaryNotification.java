/*
 * Copyright (c) 2013-2026 LabKey Corporation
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

import org.apache.commons.io.FileUtils;
import org.apache.commons.lang3.time.DateUtils;
import org.apache.commons.lang3.time.DurationFormatUtils;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.json.JSONArray;
import org.json.JSONObject;
import org.labkey.api.action.SpringActionController;
import org.labkey.api.assay.AssayProtocolSchema;
import org.labkey.api.assay.AssayProvider;
import org.labkey.api.assay.AssayService;
import org.labkey.api.audit.AuditLogService;
import org.labkey.api.audit.AuditTypeProvider;
import org.labkey.api.collections.LabKeyCollectors;
import org.labkey.api.data.CompareType;
import org.labkey.api.data.Container;
import org.labkey.api.data.ContainerFilter;
import org.labkey.api.data.ContainerManager;
import org.labkey.api.data.DbSchema;
import org.labkey.api.data.DbScope;
import org.labkey.api.data.PropertyManager;
import org.labkey.api.data.PropertyManager.WritablePropertyMap;
import org.labkey.api.data.SQLFragment;
import org.labkey.api.data.Selector;
import org.labkey.api.data.SimpleFilter;
import org.labkey.api.data.SqlSelector;
import org.labkey.api.data.TableInfo;
import org.labkey.api.data.TableSelector;
import org.labkey.api.exp.api.ExpProtocol;
import org.labkey.api.exp.api.ExperimentService;
import org.labkey.api.exp.list.ListDefinition;
import org.labkey.api.exp.list.ListService;
import org.labkey.api.exp.query.ExpRunTable;
import org.labkey.api.ldk.LDKService;
import org.labkey.api.ldk.notification.EmailTables;
import org.labkey.api.ldk.notification.Notification;
import org.labkey.api.ldk.notification.NotificationSection;
import org.labkey.api.pipeline.PipelineService;
import org.labkey.api.query.FieldKey;
import org.labkey.api.query.QueryService;
import org.labkey.api.query.UserSchema;
import org.labkey.api.security.User;
import org.labkey.api.settings.LookAndFeelProperties;
import org.labkey.api.study.Study;
import org.labkey.api.study.StudyService;
import org.labkey.api.util.HtmlString;
import org.labkey.api.util.HtmlStringBuilder;
import org.labkey.api.util.JsonUtil;
import org.labkey.ldk.LDKServiceImpl;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.text.DateFormat;
import java.text.NumberFormat;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;

public class SiteSummaryNotification implements Notification
{
    protected final static Logger log = LogManager.getLogger(SiteSummaryNotification.class);
    private static final String lastSave = "lastSave";
    private NumberFormat _pctFormat = null;

    private static final String PROP_CATEGORY = "ldk.SiteSummaryNotification";

    @Override
    public String getName()
    {
        return "Site Summary Notification";
    }

    @Override
    public String getCategory()
    {
        return "Admin";
    }

    @Override
    public boolean isAvailable(Container c)
    {
        return c.isRoot();
    }

    @Override
    public String getDescription()
    {
        return "This runs every day at 5AM and sends an email summarizing various events about the site, including usage";
    }

    @Override
    public String getEmailSubject(Container c)
    {
        return "Daily Admin Alerts: " + getDateTimeFormat(c).format(new Date());
    }

    public DateFormat getDateTimeFormat(Container c)
    {
        return new SimpleDateFormat(LookAndFeelProperties.getInstance(c).getDefaultDateTimeFormat());
    }

    @Override
    public String getCronString()
    {
        return "0 0 5 * * ?";
    }

    @Override
    public String getScheduleDescription()
    {
        return "daily at 5AM";
    }

    private Map<String, String> getSavedValues(Container c)
    {
        return PropertyManager.getProperties(c, PROP_CATEGORY);
    }

    private String getLastSaveString(Container c, Map<String, String> map)
    {
        Long lastSaveMills = map.containsKey(lastSave) ? Long.parseLong(map.get(lastSave)) : null;
        if (lastSaveMills == null)
            return "never";
        else
            return getDateTimeFormat(c).format(new Date(lastSaveMills));
    }

    private void saveValues(Container c, Map<String, String> newValues)
    {
        WritablePropertyMap map = PropertyManager.getWritableProperties(c, PROP_CATEGORY, true);

        Long lastSaveMills = map.containsKey(lastSave) ? Long.parseLong(map.get(lastSave)) : null;

        //if values have already been cached for this alert on this day, dont re-cache them.
        if (lastSaveMills != null)
        {
            if (DateUtils.isSameDay(new Date(), new Date(lastSaveMills)))
            {
                return;
            }
        }

        newValues.put(lastSave, String.valueOf(new Date().getTime()));
        map.putAll(newValues);

        // this is recording when the report was last run, which is similar to audit logging and similar activities
        // that we are comfortable treating as non-mutating.
        try (var ignored = SpringActionController.ignoreSqlUpdates())
        {
            map.save();
        }
    }

    @Override
    public HtmlString getHtmlBody(Container c, User u)
    {
        Date start = new Date();

        _pctFormat = NumberFormat.getPercentInstance();
        _pctFormat.setMaximumFractionDigits(1);

        Map<String, String> saved = getSavedValues(c);
        Map<String, String> newValues = new HashMap<>();

        HtmlStringBuilder msg = HtmlStringBuilder.of();
        HtmlStringBuilder alerts = HtmlStringBuilder.of();

        getSiteUsageStats(c, u, msg);

        getTableSizeStats(c, u, msg, alerts, saved, newValues);

        getFileRootSizes(c, u, msg, alerts, saved, newValues);

        validateContainerScopedTables(c, msg, alerts);

        //allow registering of additional sections
        Set<NotificationSection> sections = ((LDKServiceImpl)LDKServiceImpl.get()).getSiteSummaryNotificationSections();
        for (NotificationSection ns : sections)
        {
            if (ns.isAvailable(c, u))
            {
                msg.append(ns.getHtmlBody(c, u));
            }
        }

        if (!alerts.isEmpty())
        {
            alerts.insert(0, HtmlStringBuilder.unsafe("<b>The following alerts were generated:</b><p>").getHtmlString());
            alerts.unsafeAppend("<hr>");
            msg.insert(0, alerts.getHtmlString());
        }

        msg.insert(0, HtmlStringBuilder.of("This email contains a series of alerts designed for site admins.  It was run on: " + getDateTimeFormat(c).format(new Date()) + ".  Runtime: " + DurationFormatUtils.formatDurationWords((new Date()).getTime() - start.getTime(), true, true)).unsafeAppend("<p>").getHtmlString());

        saveValues(c, newValues);

        return msg.getHtmlString();
    }

    /**
     * summarize site usage in the past 7 days
     */
    private void siteUsage(final HtmlStringBuilder msg)
    {
        //different behavior depending on whether audit data has migrated
        AuditTypeProvider ap = AuditLogService.get().getAuditProvider("UserAuditEvent");
        String tableName = ap.getDomain().getStorageTableName();

        DbSchema auditSchema = DbSchema.get("audit");
        Calendar cal = Calendar.getInstance();
        cal.setTime(new Date());
        cal.add(Calendar.DATE, -7);

        SQLFragment sql = new SQLFragment()
            .SELECT().unsafeAppend("cast(a.created as date) as date, count(*) AS Logins, count(distinct a.createdby) AS DistinctUsers")
            .FROM().appendDottedIdentifiers("audit", tableName).unsafeAppend(" a")
            .WHERE().unsafeAppend("a.EventType = 'UserAuditEvent'")
            .AND().unsafeAppend("a.Comment LIKE '%logged in%'")
            .AND().unsafeAppend("a.created >= ?", cal.getTime())
            .GROUP_BY().unsafeAppend("cast(a.created as date)")
            .ORDER_BY().unsafeAppend("cast(a.created as date)");
        SqlSelector ss = new SqlSelector(auditSchema, sql);
        if (ss.getRowCount() > 0)
        {
            final SimpleDateFormat dateFormat = new SimpleDateFormat("yyyy-MM-dd");
            final SimpleDateFormat dayOfWeek = new SimpleDateFormat("E");

            msg.unsafeAppend("<b>Site Logins In The Past 7 Days:</b><br>\n");
            msg.unsafeAppend("<table border=1 style='border-collapse: collapse;'><tr style='font-weight: bold;'><td>Day of Week</td><td>Date</td><td>Logins</td><td>Distinct Users</td><td>Logins / User</td></tr>");
            ss.forEach(new Selector.ForEachBlock<>()
            {
                @Override
                public void exec(ResultSet rs) throws SQLException
                {
                    Date date = rs.getDate("date");
                    double distinct = rs.getDouble("DistinctUsers");
                    double logins = rs.getDouble("Logins");
                    double loginsPerUser = distinct == 0 ? 0 : logins / distinct;

                    msg.unsafeAppend("<tr>");
                    EmailTables.appendCells(msg,
                        dayOfWeek.format(date),
                        dateFormat.format(date),
                        NumberFormat.getInstance().format(logins),
                        NumberFormat.getInstance().format(distinct),
                        NumberFormat.getInstance().format(loginsPerUser))
                        .unsafeAppend("</tr>");
                }
            });

            msg.unsafeAppend("</table><p>\n");
        }
    }

    private void getStudySizeSummary(Container c, User u, final HtmlStringBuilder msg, final HtmlStringBuilder alerts, Map<String, String> saved, Map<String, String> toSave)
    {
        Set<? extends Study> studies = StudyService.get().getAllStudies(ContainerManager.getRoot(), u);
        String studySize = "studySize";
        if (!studies.isEmpty())
        {
            Map<String, String> newValueMap = new HashMap<>();
            JSONObject oldValueMap = null;
            if (saved.containsKey(studySize))
            {
                oldValueMap = new JSONObject(saved.get(studySize));
            }

            msg.unsafeAppend("<br><b>Study Summary:</b><br><br>");
            msg.unsafeAppend("<table border=1 style='border-collapse: collapse;'><tr style='font-weight:bold;'><td>Study Name</td><td>Container Path</td><td>Number of records</td><td>Previous Value</td><td>% Change</td></tr>");

            for (Study s : studies)
            {
                UserSchema ss = QueryService.get().getUserSchema(u, s.getContainer(), "study");
                TableSelector ts = new TableSelector(ss.getTable("studydata"));
                Long count = ts.getRowCount();

                newValueMap.put(s.getEntityId(), count.toString());
                Long previousValue = null;
                if (oldValueMap != null && oldValueMap.has(s.getEntityId()))
                {
                    previousValue = oldValueMap.getLong(s.getEntityId());
                }

                HtmlString pctChange = getPctChange(previousValue, count, 0.05, "The number of rows in the study " + Objects.toString(s.getLabel(), "") + " has changed signficiantly since the last run on " + getLastSaveString(c, saved), alerts);
                msg.unsafeAppend("<tr>");
                EmailTables.appendCells(msg,
                    s.getLabel(),
                    s.getContainer().getPath(),
                    NumberFormat.getInstance().format(count),
                    previousValue == null ? "" : NumberFormat.getInstance().format(previousValue))
                    .append(pctChange)
                    .unsafeAppend("</tr>");
            }

            msg.unsafeAppend("</table>");

            if (!newValueMap.isEmpty())
                toSave.put(studySize, new JSONObject(newValueMap).toString());
        }
    }

    private HtmlString getPctChange(Long oldVal, Long newVal, double threshold, String message, HtmlStringBuilder alerts)
    {
        if (oldVal == null || newVal == null || oldVal == 0)
        {
            return HtmlString.unsafe("<td></td>");
        }

        double pct = (newVal.doubleValue() / oldVal.doubleValue()) - 1.0;
        HtmlStringBuilder cell = HtmlStringBuilder.unsafe("<td");
        if (Math.abs(pct) > threshold)
        {
            cell.unsafeAppend(" style='background-color:yellow;'");
            alerts.append(message).unsafeAppend("<br>");
        }

        return cell.unsafeAppend(">").append(_pctFormat.format(pct)).unsafeAppend("</td>").getHtmlString();
    }

    private void getPipelineJobCount(Container c, User u, final HtmlStringBuilder msg)
    {
        TableInfo jobs = PipelineService.get().getJobsTable(u, c);
        SimpleFilter filter = new SimpleFilter(FieldKey.fromString("modified"), "-1d", CompareType.DATE_GTE);
        TableSelector ts = new TableSelector(jobs, filter, null);
        long count = ts.getRowCount();

        msg.append("Pipeline jobs created/modified in the past 24 hours: " + count).unsafeAppend("<br>");
    }

    private void validateContainerScopedTables(Container c, final HtmlStringBuilder msg, final HtmlStringBuilder alerts)
    {
        LDKServiceImpl service = (LDKServiceImpl)LDKServiceImpl.get();
        List<String> errors = service.validateContainerScopedTables(true);

        if (!errors.isEmpty())
        {
            msg.unsafeAppend("There were errors with container scoped tables.  This means there are inappropriate duplicate values in the underlying data<p>");
            msg.append(errors.stream().map(HtmlString::of).collect(LabKeyCollectors.joining(HtmlString.unsafe("<br>"))));
            msg.unsafeAppend("<br><hr>");

            alerts.unsafeAppend("There are errors with container scoped tables.  See below for more information<br>");
        }
    }

    private void getFileRootSizes(Container c, User u, final HtmlStringBuilder msg, final HtmlStringBuilder alerts, Map<String, String> saved, Map<String, String> toSave)
    {
        msg.unsafeAppend("<br><b>File Root Sizes:</b><br><br>");

        String fileRootSizes = "fileRootSizes";
        String fileRootCounts = "fileRootCounts";

        Map<String, String> newValueMap = new HashMap<>();
        JSONObject oldValueMap = saved.containsKey(fileRootSizes) ? new JSONObject(saved.get(fileRootSizes)) : null;

        Map<String, String> newValueMapCounts = new HashMap<>();
        JSONObject oldValueMapCounts = saved.containsKey(fileRootCounts) ? new JSONObject(saved.get(fileRootCounts)) : null;

        JSONArray ret = new JSONArray();
        ret.put(LDKService.get().getContainerSizeJson(c, u, false, true));
        for (Container child : c.getChildren())
        {
            if (!child.isWorkbook())
                ret.put(LDKService.get().getContainerSizeJson(child, u, false, true));
        }

        msg.unsafeAppend("<table border=1 style='border-collapse: collapse;'><tr style='font-weight:bold;'>");
        msg.unsafeAppend("<td>Folder Path</td><td>File Path</td><td>Size</td><td>Previous Value</td><td>% Change</td><td>Total Files</td><td>Previous Value</td><td>% Change</td></tr>");

        for (JSONObject json : JsonUtil.toJSONObjectList(ret))
        {
            if (json.has("fileRoots"))
            {
                JSONArray fileRoots = json.getJSONArray("fileRoots");
                for (JSONObject fr : JsonUtil.toJSONObjectList(fileRoots))
                {
                    //find previous value for filesize
                    String key = json.getString("path");
                    Long size = fr.has("rootSizeInt") ? fr.getLong("rootSizeInt") : null;

                    newValueMap.put(key, size == null ? null : String.valueOf(size));
                    Long previousSize = null;
                    if (oldValueMap != null && oldValueMap.has(key))
                    {
                        previousSize = oldValueMap.get(key) == null || "null".equals(oldValueMap.get(key)) ? null : oldValueMap.getLong(key);
                    }

                    String formattedPreviousSize = previousSize == null ? "" : FileUtils.byteCountToDisplaySize(previousSize);
                    HtmlString pctChange = getPctChange(previousSize, size, 0.05, "The size of files under the root for the container: " + key + " has changed signficiantly since the last run on " + getLastSaveString(c, saved), alerts);

                    //then do the same for file count
                    String fileCountKey = json.getString("path");
                    Long totalFiles = fr.has("totalFiles") ? fr.getLong("totalFiles") : null;

                    newValueMapCounts.put(fileCountKey, totalFiles == null ? null : totalFiles.toString());
                    Long previousCount = null;
                    if (oldValueMapCounts != null && oldValueMapCounts.has(fileCountKey))
                    {
                        previousCount = oldValueMapCounts.get(key) == null || "null".equals(oldValueMapCounts.get(key)) ? null : oldValueMapCounts.getLong(fileCountKey);
                    }
                    String formattedPreviousCount = previousCount == null ? "" : NumberFormat.getInstance().format(previousCount);
                    HtmlString pctChange2 = getPctChange(previousCount, totalFiles, 0.05, "The total number of files under the root for the container: " + key + " has changed signficiantly since the last run on " + getLastSaveString(c, saved), alerts);

                    msg.unsafeAppend("<tr>");
                    EmailTables.appendCells(msg,
                        json.getString("path"),
                        fr.getString("rootPath"),
                        fr.getString("rootSize"),
                        formattedPreviousSize)
                        .append(pctChange);
                    EmailTables.appendCells(msg,
                        totalFiles == null ? "" : NumberFormat.getInstance().format(totalFiles),
                        formattedPreviousCount)
                        .append(pctChange2)
                        .unsafeAppend("</td></tr>");
                }
            }
        }

        msg.unsafeAppend("</table><br>");
        msg.unsafeAppend("<hr>");

        if (!newValueMap.isEmpty())
            toSave.put(fileRootSizes, new JSONObject(newValueMap).toString());
        if (!newValueMapCounts.isEmpty())
            toSave.put(fileRootCounts, new JSONObject(newValueMapCounts).toString());
    }

    private void getSiteUsageStats(Container c, User u, final HtmlStringBuilder msg)
    {
        msg.unsafeAppend("<br>The following items are designed to give a summary of recent site usage:<br><br>");

        siteUsage(msg);

        msg.unsafeAppend("<b>Other Misc Statistics:</b><br><br>");

        getPipelineJobCount(c, u, msg);

        msg.unsafeAppend("<hr>");
    }

    private void getTableSizeStats(Container c, User u, final HtmlStringBuilder msg, final HtmlStringBuilder alerts, final Map<String, String> saved, Map<String, String> toSave)
    {
        SQLFragment sql = new SQLFragment("SELECT nspname as schemaName, relname as tableName, reltuples as rowcnt FROM pg_class C LEFT JOIN pg_namespace N ON (N.oid = C.relnamespace) WHERE nspname NOT IN ('pg_catalog', 'information_schema') AND relkind='r' ORDER BY reltuples DESC limit 20");

        msg.unsafeAppend("<br>The following items are designed to give an overview of the amount of data stored in this site:<br><br>");
        String tableSizes = "tableSizes";

        msg.unsafeAppend("<br><b>The top 20 largest tables, by row count:</b><br><br>");
        msg.unsafeAppend("<table border=1 style='border-collapse: collapse;'><tr style='font-weight:bold;'><td>Schema</td><td>Table</td><td># of Rows</td><td>Previous Value</td><td>% Change</td></tr>");

        SqlSelector ss = new SqlSelector(DbScope.getLabKeyScope(), sql);

        final Map<String, String> newValueMap = new HashMap<>();
        final JSONObject oldValueMap = saved.containsKey(tableSizes) ? new JSONObject(saved.get(tableSizes)) : null;

        ss.forEach(new Selector.ForEachBlock<>()
        {
            @Override
            public void exec(ResultSet object) throws SQLException
            {
                Long total = object.getLong("rowcnt");
                String schema = object.getString("schemaName");
                String table = object.getString("tableName");
                String key = schema + "." + table;

                newValueMap.put(key, total.toString());
                Long previousValue = null;
                if (oldValueMap != null && oldValueMap.has(key))
                {
                    previousValue = oldValueMap.getLong(key);
                }

                HtmlString pctChange = getPctChange(previousValue, total, 0.05, "The number of rows in the table " + key + " has changed signficiantly since the last run on " + getLastSaveString(c, saved), alerts);
                msg.unsafeAppend("<tr>");
                EmailTables.appendCells(msg,
                    schema,
                    table,
                    NumberFormat.getInstance().format(total),
                    previousValue == null ? "" : NumberFormat.getInstance().format(previousValue))
                    .append(pctChange)
                    .unsafeAppend("</tr>");
            }
        });

        msg.unsafeAppend("</table><br>");

        if (!newValueMap.isEmpty())
            toSave.put(tableSizes, new JSONObject(newValueMap).toString());

        getDBSize(msg);
        getStudySizeSummary(c, u, msg, alerts, saved, toSave);
        getAssayRunSummary(c, u, msg, alerts, saved, toSave);
        getListSummary(c, u, msg, alerts, saved, toSave);

        msg.unsafeAppend("<hr>");
    }

    private void getDBSize(final HtmlStringBuilder msg)
    {
        SqlSelector ss = new SqlSelector(DbScope.getLabKeyScope(), new SQLFragment("SELECT pg_database_size(?) As size", DbScope.getLabKeyScope().getDatabaseName()));
        Map<String, Object>[] maps = ss.getMapArray();
        if (maps.length > 0)
        {
            Long size = Long.parseLong(maps[0].get("size").toString());
            msg.append("Size of LabKey DB: " + FileUtils.byteCountToDisplaySize(size)).unsafeAppend("<br>");
        }
    }

    private void getListSummary(Container c, User u, final HtmlStringBuilder msg, final HtmlStringBuilder alerts, Map<String, String> saved, Map<String, String> toSave)
    {
        msg.unsafeAppend("<br><b>Lists Summary:</b><br><br>");

        String listSizes = "listSizes";
        final Map<String, String> newValueMap = new HashMap<>();
        final JSONObject oldValueMap = saved.containsKey(listSizes) ? new JSONObject(saved.get(listSizes)) : null;

        DbSchema schema = DbSchema.get("list");
        Map<ListDefinition, Long> listMap = new HashMap<>();
        appendListsForContainer(ContainerManager.getRoot(), u, listMap);

        int listCount = schema.getTableNames().size();
        msg.append("Total # of Lists: " + NumberFormat.getInstance().format(listCount)).unsafeAppend("<br><br>");

        int maxLists = 20;
        msg.append("Top " + maxLists + " Lists By Size:").unsafeAppend("<br>");

        List<Map.Entry<ListDefinition, Long>> list = new ArrayList<>(listMap.entrySet());
        list.sort((e1, e2) -> e2.getValue().compareTo(e1.getValue()));

        msg.unsafeAppend("<table border=1 style='border-collapse: collapse;'>");
        msg.unsafeAppend("<tr style='font-weight:bold;'><td>Table Name</td><td>Container Path</td><td># of Rows</td><td>Previous Value</td><td>% Change</td></tr>");

        for (Map.Entry<ListDefinition, Long> entry : list.subList(0, Math.min(maxLists, list.size())))
        {
            ListDefinition ld = entry.getKey();
            String key = ld.getContainer().getId() + "||" + ld.getName();

            newValueMap.put(key, entry.getValue().toString());
            Long previousValue = null;
            if (oldValueMap != null && oldValueMap.has(key))
            {
                previousValue = oldValueMap.getLong(key);
            }

            HtmlString pctChange = getPctChange(previousValue, entry.getValue(), 0.05, "The size of the list " + ld.getName() + " has changed signficiantly since the last run on " + getLastSaveString(c, saved), alerts);

            if (ld != null)
            {
                msg.unsafeAppend("<tr>");
                EmailTables.appendCells(msg,
                    ld.getName(),
                    ld.getContainer().getPath(),
                    NumberFormat.getInstance().format(entry.getValue()),
                    previousValue == null ? "" : NumberFormat.getInstance().format(previousValue))
                    .append(pctChange)
                    .unsafeAppend("</tr>");
            }

            if (!newValueMap.isEmpty())
                toSave.put(listSizes, new JSONObject(newValueMap).toString());
        }

        msg.unsafeAppend("</table><br>");
    }

    private void appendListsForContainer(Container c, User u, Map<ListDefinition, Long> listMap)
    {
        Map<String, ListDefinition> map = ListService.get().getLists(c);
        if (map != null && !map.isEmpty())
        {
            for (ListDefinition ld : map.values())
            {
                TableInfo ti = ld.getTable(u);
                if (ti != null)
                {
                    Long rowCount = new TableSelector(ti).getRowCount();
                    listMap.put(ld, rowCount);
                }
            }
        }

        for (Container child : ContainerManager.getChildren(c))
        {
            if (!child.isWorkbook())
                appendListsForContainer(child, u, listMap);
        }
    }

    private void getAssayRunSummary(Container c, User u, final HtmlStringBuilder msg, final HtmlStringBuilder alerts, Map<String, String> saved, Map<String, String> toSave)
    {
        Map<String, Map<ExpProtocol, Long[]>> providerMap = new TreeMap<>();
        String assayResultSize = "assayResultSize";

        for (ExpProtocol p : ExperimentService.get().getAllExpProtocols())
        {
            AssayProvider ap = AssayService.get().getProvider(p);
            if (ap == null)
                continue;

            Map<ExpProtocol, Long[]> protocolMap = providerMap.get(ap.getName());
            if (protocolMap == null)
                protocolMap = new TreeMap<>();

            ExpRunTable tiRun = AssayService.get().createRunTable(p, ap, u, p.getContainer(), ContainerFilter.getUnsafeEverythingFilter());
            TableSelector tsRun = new TableSelector(tiRun);

            AssayProtocolSchema schema = ap.createProtocolSchema(u, p.getContainer(), p, null);
            TableInfo tiResult = schema.createDataTable(ContainerFilter.getUnsafeEverythingFilter());
            TableSelector tsResult = new TableSelector(tiResult);

            protocolMap.put(p, new Long[]{tsRun.getRowCount(), tsResult.getRowCount()});

            providerMap.put(ap.getName(), protocolMap);
        }

        msg.unsafeAppend("<br><b>Assay Summary:</b><br><br>");
        msg.unsafeAppend("<table border=1 style='border-collapse: collapse;'><tr style='font-weight:bold;'><td>Provider</td><td>Protocol</td><td>Container Path</td><td># Runs</td><td># Results</td><td>Previous Value</td><td>% Change</td></tr>");

        Map<String, String> newValueMap = new HashMap<>();
        JSONObject oldValueMap = saved.containsKey(assayResultSize) ? new JSONObject(saved.get(assayResultSize)) : null;

        for (String ap : providerMap.keySet())
        {
            Map<ExpProtocol, Long[]> protocolMap = providerMap.get(ap);
            for (ExpProtocol p : protocolMap.keySet())
            {
                Long[] totals = protocolMap.get(p);
                String key = String.valueOf(p.getRowId());

                newValueMap.put(key, totals[1].toString());
                Long previousValue = null;
                if (oldValueMap != null && oldValueMap.has(key))
                {
                    previousValue = oldValueMap.getLong(key);
                }

                HtmlString pctChange = getPctChange(previousValue, totals[1], 0.05, "The number of assay results for " + p.getName() + " has changed signficiantly since the last run on " + getLastSaveString(c, saved), alerts);
                msg.unsafeAppend("<tr>");
                EmailTables.appendCells(msg,
                    ap,
                    p.getName(),
                    p.getContainer().getPath(),
                    NumberFormat.getInstance().format(totals[0]),
                    NumberFormat.getInstance().format(totals[1]),
                    previousValue == null ? "" : NumberFormat.getInstance().format(previousValue))
                    .append(pctChange)
                    .unsafeAppend("</tr>");
            }
        }
        msg.unsafeAppend("</table><br>");

        if (!newValueMap.isEmpty())
            toSave.put(assayResultSize, new JSONObject(newValueMap).toString());
    }
}