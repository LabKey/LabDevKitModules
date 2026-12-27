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
package org.labkey.laboratory.notification;

import org.apache.commons.io.FileUtils;
import org.apache.commons.lang3.time.DateUtils;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.json.JSONArray;
import org.json.JSONObject;
import org.labkey.api.action.SpringActionController;
import org.labkey.api.data.Container;
import org.labkey.api.data.CoreSchema;
import org.labkey.api.data.PropertyManager;
import org.labkey.api.data.PropertyManager.WritablePropertyMap;
import org.labkey.api.data.SimpleFilter;
import org.labkey.api.data.TableInfo;
import org.labkey.api.data.TableSelector;
import org.labkey.api.laboratory.DataProvider;
import org.labkey.api.laboratory.LaboratoryService;
import org.labkey.api.laboratory.SummaryNavItem;
import org.labkey.api.ldk.LDKService;
import org.labkey.api.ldk.notification.EmailTables;
import org.labkey.api.ldk.notification.Notification;
import org.labkey.api.module.Module;
import org.labkey.api.query.FieldKey;
import org.labkey.api.security.User;
import org.labkey.api.util.HtmlString;
import org.labkey.api.util.HtmlStringBuilder;
import org.labkey.api.util.JsonUtil;

import java.text.NumberFormat;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

public class LabSummaryNotification implements Notification
{
    protected final static Logger log = LogManager.getLogger(LabSummaryNotification.class);
    protected final static SimpleDateFormat _dateFormat = new SimpleDateFormat("yyyy-MM-dd");
    protected final static SimpleDateFormat _dateTimeFormat = new SimpleDateFormat("yyyy-MM-dd kk:mm");
    private static final String lastSave = "lastSave";
    private NumberFormat _pctFormat = null;
    private final Module _owner;
    private static final String PROP_CATEGORY = "laboratory.LabSummaryNotification";

    public LabSummaryNotification(Module owner)
    {
        _owner = owner;
    }

    @Override
    public String getName()
    {
        return "Lab Summary Notification";
    }

    @Override
    public String getCategory()
    {
        return "Laboratory";
    }

    @Override
    public boolean isAvailable(Container c)
    {
        return c.getActiveModules().contains(_owner);
    }

    @Override
    public String getDescription()
    {
        return "This creates a report summarizing laboratory data usage";
    }

    @Override
    public String getEmailSubject(Container c)
    {
        return "Lab Data Summary: " + _dateTimeFormat.format(new Date());
    }

    @Override
    public String getCronString()
    {
        return "0 0 11 1 * ?";
    }

    @Override
    public String getScheduleDescription()
    {
        return "on the 1st of each month at 11AM";
    }

    private Map<String, String> getSavedValues(Container c)
    {
        return PropertyManager.getProperties(c, PROP_CATEGORY);
    }

    private void saveValues(Container c, Map<String, String> saved, Map<String, String> newValues)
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

    private HtmlString getPctChange(Long oldVal, Long newVal, double threshold)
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
        }

        return cell.unsafeAppend(">").append(_pctFormat.format(pct)).unsafeAppend("</td>").getHtmlString();
    }

    @Override
    public HtmlString getHtmlBody(Container c, User u)
    {
        _pctFormat = NumberFormat.getPercentInstance();
        _pctFormat.setMaximumFractionDigits(1);

        Map<String, String> saved = getSavedValues(c);
        Map<String, String> newValues = new HashMap<>();

        HtmlStringBuilder msg = HtmlStringBuilder.of();

        //getSecurityStats(c, u, msg, saved, newValues);
        getWorkbookSummary(c, u, msg, saved, newValues);
        getDataSummary(c, u, msg, saved, newValues);
        getFileSummary(c, u, msg, saved, newValues);

        msg.insert(0, HtmlStringBuilder.of("This email contains a summary of data and file usage.  It was run on: " + _dateTimeFormat.format(new Date()) + ".").unsafeAppend("<p></p>").getHtmlString());

        saveValues(c, saved, newValues);

        return msg.getHtmlString();
    }

    public void getSecurityStats(Container c, User u, final HtmlStringBuilder msg, Map<String, String> saved, Map<String, String> toSave)
    {

    }

    public void getWorkbookSummary(Container c, User u, final HtmlStringBuilder msg, Map<String, String> saved, Map<String, String> toSave)
    {
        msg.unsafeAppend("<br><b>Workbook Summary:</b><br>");

        msg.unsafeAppend("<table border=1 style='border-collapse: collapse;'>");
        msg.unsafeAppend("<tr style='font-weight:bold;'><td>Folder</td><td># of Workbooks</td><td>Previous Value</td><td>% Change</td></tr>");

        String rowCount = "workbookCount";
        Map<String, String> newValueMap = new HashMap<>();
        JSONObject oldValueMap = saved.containsKey(rowCount) ? new JSONObject(saved.get(rowCount)) : null;

        Map<String, Long> totals = new TreeMap<>();
        TableInfo containers = CoreSchema.getInstance().getTableInfoContainers();

        //first add this container
        SimpleFilter filter1 = new SimpleFilter(FieldKey.fromString("Type"), "workbook");
        filter1.addCondition(FieldKey.fromString("Parent"), c.getId());
        TableSelector ts = new TableSelector(containers, filter1, null);
        totals.put(c.getPath(), ts.getRowCount());

        //then children
        for (Container child : c.getChildren())
        {
            if (child.isWorkbook())
                continue;

            SimpleFilter filter2 = new SimpleFilter(FieldKey.fromString("Type"), "workbook");
            filter2.addCondition(FieldKey.fromString("Parent"), child.getId());
            TableSelector ts2 = new TableSelector(containers, filter2, null);
            totals.put(child.getPath(), ts2.getRowCount());
        }

        for (String folderPath : totals.keySet())
        {
            String key = folderPath;
            Long total = totals.get(folderPath);
            total = total == null ? 0L : total;

            newValueMap.put(key, total.toString());
            Long previousCount = null;
            if (oldValueMap != null && oldValueMap.has(key))
            {
                previousCount = oldValueMap.getLong(key);
            }

            String formattedTotal = total == null ? "" : NumberFormat.getInstance().format(total);
            String formattedPreviousCount = previousCount == null ? "" : NumberFormat.getInstance().format(previousCount);
            HtmlString pctChange = getPctChange(previousCount, total, 0.05);

            msg.unsafeAppend("<tr>");
            EmailTables.appendCells(msg,
                folderPath,
                formattedTotal,
                formattedPreviousCount)
                .append(pctChange)
                .unsafeAppend("</tr>");
        }

        msg.unsafeAppend("</table><p></p><hr>");

        if (!newValueMap.isEmpty())
            toSave.put(rowCount, new JSONObject(newValueMap).toString());
    }

    public void getDataSummary(Container c, User u, final HtmlStringBuilder msg, Map<String, String> saved, Map<String, String> toSave)
    {
        msg.unsafeAppend("<br><b>Data Summary:</b><br>");

        msg.unsafeAppend("<table border=1 style='border-collapse: collapse;'>");
        msg.unsafeAppend("<tr style='font-weight:bold;'><td>Name</td><td># of Rows</td><td>Previous Value</td><td>% Change</td></tr>");

        String rowCount = "rowCount";
        Map<String, String> newValueMap = new HashMap<>();
        JSONObject oldValueMap = saved.containsKey(rowCount) ? new JSONObject(saved.get(rowCount)) : null;

        Set<DataProvider> providers = LaboratoryService.get().getDataProviders();
        List<SummaryNavItem> items = new ArrayList<>();
        for (DataProvider dp : providers)
        {
            items.addAll(dp.getSummary(c, u));
        }

        LaboratoryService.get().sortNavItems(items);

        for (SummaryNavItem item : items)
        {
            String key = item.getPropertyManagerKey();
            Long total = item.getRowCount(c, u);
            total = total == null ? 0L : total;

            newValueMap.put(key, total.toString());
            Long previousCount = null;
            if (oldValueMap != null && oldValueMap.has(key))
            {
                previousCount = oldValueMap.getLong(key);
            }

            String formattedTotal = total == null ? "" : NumberFormat.getInstance().format(total);
            String formattedPreviousCount = previousCount == null ? "" : NumberFormat.getInstance().format(previousCount);
            HtmlString pctChange = getPctChange(previousCount, total, 0.05);

            msg.unsafeAppend("<tr>");
            EmailTables.appendCells(msg,
                item.getLabel(),
                formattedTotal,
                formattedPreviousCount)
                .append(pctChange)
                .unsafeAppend("</tr>");
        }

        msg.unsafeAppend("</table><p></p><hr>");

        if (!newValueMap.isEmpty())
            toSave.put(rowCount, new JSONObject(newValueMap).toString());
    }

    public void getFileSummary(Container c, User u, final HtmlStringBuilder msg, Map<String, String> saved, Map<String, String> toSave)
    {
        msg.unsafeAppend("<br><b>File Usage:</b><br>");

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

                    newValueMap.put(key, String.valueOf(size));
                    Long previousSize = null;
                    if (oldValueMap != null && oldValueMap.has(key))
                    {
                        previousSize = oldValueMap.getLong(key);
                    }

                    String formattedPreviousSize = previousSize == null ? "" : FileUtils.byteCountToDisplaySize(previousSize);
                    HtmlString pctChange = getPctChange(previousSize, size, 0.05);

                    //then do the same for file count
                    String fileCountKey = json.getString("path");
                    Long totalFiles = fr.has("totalFiles") ? fr.getLong("totalFiles") : null;

                    newValueMapCounts.put(fileCountKey, String.valueOf(totalFiles));
                    Long previousCount = null;
                    if (oldValueMapCounts != null && oldValueMapCounts.has(fileCountKey))
                    {
                        previousCount = oldValueMapCounts.getLong(fileCountKey);
                    }
                    String formattedPreviousCount = previousCount == null ? "" : NumberFormat.getInstance().format(previousCount);
                    HtmlString pctChange2 = getPctChange(previousCount, totalFiles, 0.05);

                    msg.unsafeAppend("<tr>");
                    EmailTables.appendCells(msg,
                        json.getString("path"),
                        fr.getString("rootPath"),
                        fr.getString("rootSize"),
                        formattedPreviousSize)
                        .append(pctChange);
                    EmailTables.appendCells(msg,
                        NumberFormat.getInstance().format(totalFiles),
                        formattedPreviousCount)
                        .append(pctChange2)
                        .unsafeAppend("</tr>");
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
}
