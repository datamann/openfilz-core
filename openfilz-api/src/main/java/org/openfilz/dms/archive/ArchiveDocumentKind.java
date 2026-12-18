package org.openfilz.dms.archive;

public enum ArchiveDocumentKind {
    APPROVED_PROTOCOL, SIGNED_COPY, MEETING_ATTACHMENT, WORKING_DOCUMENT;

    public boolean immutableArtifact() {
        return this == APPROVED_PROTOCOL || this == SIGNED_COPY;
    }
}
