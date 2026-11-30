package org.uygar.postit.integrations;

import java.util.List;

/**
 * A service that can be asked for new items (a feed, a web page, a JSON API...).
 * Services that push items instead (the webhook) do not implement it.
 */
public interface Source {

    List<SourceItem> fetch(Connection connection, IntegrationContext context) throws Exception;

}
