package com.cndrih.cnai.ui.components.chat

import org.junit.Assert.assertEquals
import org.junit.Test

class ChatFileAttachmentPreviewTest {
    @Test fun classifiesImagesAndVideos() {
        assertEquals(ChatAttachmentPreviewKind.Image, chatAttachmentPreviewKind("portrait.webp"))
        assertEquals(ChatAttachmentPreviewKind.Video, chatAttachmentPreviewKind("clip.mp4"))
    }
    @Test fun classifiesAudioAndPdf() {
        assertEquals(ChatAttachmentPreviewKind.Audio, chatAttachmentPreviewKind("voice-note.m4a"))
        assertEquals(ChatAttachmentPreviewKind.Pdf, chatAttachmentPreviewKind("resume.pdf"))
    }
    @Test fun classifiesOfficeFiles() {
        assertEquals(ChatAttachmentPreviewKind.Word, chatAttachmentPreviewKind("resume.docx"))
        assertEquals(ChatAttachmentPreviewKind.Spreadsheet, chatAttachmentPreviewKind("budget.xlsx"))
        assertEquals(ChatAttachmentPreviewKind.Presentation, chatAttachmentPreviewKind("deck.pptx"))
    }
    @Test fun findsAssistantOutputFilesWithSpacesInsideInlineCode() {
        assertEquals(
            listOf("/storage/emulated/0/My CV/preview/CV_updated.pdf"),
            extractAssistantPreviewPaths("Preview: ` /storage/emulated/0/My CV/preview/CV_updated.pdf `"),
        )
    }
    @Test fun ignoresUnsupportedAndNonAbsolutePaths() {
        assertEquals(
            emptyList<String>(),
            extractAssistantPreviewPaths("`relative/report.pdf` `https://example.test/image.png` `/tmp/script.sh`"),
        )
    }
    @Test fun directoriesAndUnknownFilesStayGeneric() {
        assertEquals(ChatAttachmentPreviewKind.Directory, chatAttachmentPreviewKind("files", directory = true))
        assertEquals(ChatAttachmentPreviewKind.Other, chatAttachmentPreviewKind("archive.7z"))
    }
}
