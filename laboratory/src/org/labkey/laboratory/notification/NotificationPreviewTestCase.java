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

import org.junit.Test;
import org.labkey.api.data.Container;
import org.labkey.api.data.PropertyManager;
import org.labkey.api.data.PropertyManager.WritablePropertyMap;
import org.labkey.api.module.ModuleLoader;
import org.labkey.api.security.permissions.AbstractContainerScopingTest;
import org.labkey.api.view.ActionURL;
import org.labkey.laboratory.LaboratoryModule;
import org.springframework.mock.web.MockHttpServletResponse;

/** Tests LDK's preview page here because it needs a registered notification that is available outside the root. */
public class NotificationPreviewTestCase extends AbstractContainerScopingTest
{
    @Test
    public void testPreview() throws Exception
    {
        Container parent = createContainer("Preview", ModuleLoader.getInstance().getModule(LaboratoryModule.class));
        createChildContainer(parent, "Cats & Dogs");

        WritablePropertyMap config = PropertyManager.getWritableProperties(parent, "org.labkey.ldk.notifications.config", true);
        config.put("user", String.valueOf(getAdmin().getUserId()));
        config.save();

        ActionURL url = new ActionURL("ldk", "runNotification", parent).addParameter("key", LabSummaryNotification.class.getCanonicalName());
        MockHttpServletResponse response = get(url, getAdmin());
        assertStatus(200, response);

        String html = response.getContentAsString();
        for (String expected : new String[]{
            "<br><b>Workbook Summary:</b><br><table border=1 style='border-collapse: collapse;'>",
            "<tr><td>" + parent.getPath() + "/Cats &amp; Dogs</td><td>0</td>"})
        {
            assertTrue("Expected " + expected + " in " + html, html.contains(expected));
        }
    }
}
