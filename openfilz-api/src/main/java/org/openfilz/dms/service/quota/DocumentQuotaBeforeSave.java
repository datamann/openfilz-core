package org.openfilz.dms.service.quota;

import lombok.RequiredArgsConstructor;
import org.openfilz.dms.entity.Document;
import org.springframework.data.r2dbc.mapping.OutboundRow;
import org.springframework.data.r2dbc.mapping.event.BeforeSaveCallback;
import org.springframework.data.relational.core.sql.SqlIdentifier;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

/** The repository fragment retains the quota lock through commit. */
@Component
@RequiredArgsConstructor
public class DocumentQuotaBeforeSave implements BeforeSaveCallback<Document> {
    private final DocumentQuotaWriteGuard guard;
    @Override
    public Mono<Document> onBeforeSave(Document entity, OutboundRow row, SqlIdentifier table) {
        return guard.check(entity).thenReturn(entity);
    }
}
