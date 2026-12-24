package io.orchestrix.core.document;

import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Uploaded PDFs and their page previews. They are kept in PostgreSQL so that the API and any number
 * of workers can reach them without a shared filesystem.
 */
@Repository
public class DocumentStore {

    /** A stored document with the state of its workflow. */
    public record Document(UUID id, String tenantId, UUID workflowId, String filename, long sizeBytes,
                           int pageCount, boolean slowMotion, Instant createdAt, String status, int pagesDone) {
    }

    private static final String SELECT = """
            SELECT d.id, d.tenant_id, d.workflow_id, d.filename, d.size_bytes, d.page_count, d.slow_motion,
                   d.created_at, w.status,
                   (SELECT COUNT(*) FROM jobs j WHERE j.workflow_id = d.workflow_id
                     AND j.type = 'document.page' AND j.status = 'COMPLETED') AS pages_done
              FROM documents d JOIN workflows w ON w.id = d.workflow_id
            """;

    private static final RowMapper<Document> MAPPER = (rs, row) -> new Document(
            rs.getObject("id", UUID.class), rs.getString("tenant_id"), rs.getObject("workflow_id", UUID.class),
            rs.getString("filename"), rs.getLong("size_bytes"), rs.getInt("page_count"),
            rs.getBoolean("slow_motion"), rs.getTimestamp("created_at").toInstant(), rs.getString("status"),
            rs.getInt("pages_done"));

    private final JdbcClient jdbc;

    public DocumentStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** The workflow must already have been written in the current transaction. */
    public void insert(UUID id, String tenantId, UUID workflowId, String filename, int pageCount,
                       boolean slowMotion, byte[] content) {
        jdbc.sql("""
                        INSERT INTO documents (id, tenant_id, workflow_id, filename, size_bytes, page_count,
                                               slow_motion, content)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?)""")
                .params(id, tenantId, workflowId, filename, (long) content.length, pageCount, slowMotion, content)
                .update();
    }

    public Optional<Document> find(UUID id) {
        return jdbc.sql(SELECT + " WHERE d.id = ?").param(id).query(MAPPER).optional();
    }

    /** Newest first. @param tenantId tenant to list, or null for all */
    public List<Document> list(String tenantId, int limit) {
        if (tenantId == null) {
            return jdbc.sql(SELECT + " ORDER BY d.created_at DESC LIMIT ?").param(limit).query(MAPPER).list();
        }
        return jdbc.sql(SELECT + " WHERE d.tenant_id = ? ORDER BY d.created_at DESC LIMIT ?")
                .params(tenantId, limit).query(MAPPER).list();
    }

    /** The tenant must be the owner: page jobs can be submitted by hand with any document id. */
    public Optional<byte[]> content(UUID id, String tenantId) {
        return jdbc.sql("SELECT content FROM documents WHERE id = ? AND tenant_id = ?").params(id, tenantId)
                .query((rs, row) -> rs.getBytes(1)).optional();
    }

    /** Replaces an earlier preview, because a page may be processed more than once. */
    public void savePreview(UUID documentId, int page, byte[] png) {
        jdbc.sql("""
                        INSERT INTO document_pages (document_id, page_number, preview) VALUES (?, ?, ?)
                        ON CONFLICT (document_id, page_number) DO UPDATE SET preview = EXCLUDED.preview""")
                .params(documentId, page, png).update();
    }

    public Optional<byte[]> preview(UUID documentId, int page) {
        return jdbc.sql("SELECT preview FROM document_pages WHERE document_id = ? AND page_number = ?")
                .params(documentId, page).query((rs, row) -> rs.getBytes(1)).optional();
    }

    public List<Integer> previewPages(UUID documentId) {
        return jdbc.sql("SELECT page_number FROM document_pages WHERE document_id = ?").param(documentId)
                .query(Integer.class).list();
    }
}
