package com.offercoach.interview.resume.application;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.offercoach.identity.application.port.UserRepository;
import com.offercoach.interview.document.DocumentTextExtractor;
import com.offercoach.interview.resume.application.port.ResumeRepository;
import com.offercoach.interview.resume.domain.Resume;
import com.offercoach.interview.storage.FileStorage;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/**
 * 看门狗超时退款后，迟到或重复的解析 worker 不得把简历改回 PARSING/READY（否则形成「已退款仍解析成功」）。
 */
class ResumeParseExecutorTest {

    @Test
    void skipsLateWorkerWhenResumeNoLongerParsing() {
        ResumeRepository resumeRepository = mock(ResumeRepository.class);
        FileStorage fileStorage = mock(FileStorage.class);
        DocumentTextExtractor extractor = mock(DocumentTextExtractor.class);
        ResumeStructurer structurer = mock(ResumeStructurer.class);
        ResumeParseFinalizer finalizer = mock(ResumeParseFinalizer.class);
        ResumeOcrFallback ocr = mock(ResumeOcrFallback.class);
        UserRepository userRepository = mock(UserRepository.class);
        Resume resume = Resume.uploaded(7L, "简历", "key", "a.pdf", "application/pdf", 100, "sha", true);
        when(resumeRepository.findAny(5L)).thenReturn(Optional.of(resume));
        when(finalizer.markParsing(5L)).thenReturn(false);

        ResumeParseExecutor executor = new ResumeParseExecutor(
                resumeRepository, fileStorage, extractor, structurer, finalizer, ocr, userRepository);

        executor.execute(5L);

        verify(finalizer).markParsing(5L);
        verify(finalizer, never()).markReady(anyLong(), anyString(), any(), anyInt());
        verifyNoInteractions(fileStorage, extractor, structurer, ocr, userRepository);
    }
}
