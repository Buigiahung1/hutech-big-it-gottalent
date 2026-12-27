package com.uth.smsguard

import org.junit.Assert.*
import org.junit.Test

class NewsPhotoTest {
    @Test fun originalMetadata() {
        val page = """<meta content="/media/bca-media/a.jpg?x=1&amp;y=2" property='og:image'>"""
        assertEquals("https://www.bocongan.gov.vn/media/bca-media/a.jpg?x=1&y=2", NewsPhoto.extract(page))
    }
    @Test fun doNotLoadUnrelatedResources() {
        for (src in listOf("http://bocongan.gov.vn/media/a.jpg","https://other.invalid/media/a.png","//other.invalid/media/a.jpg","/images/logo.png","https://bocongan.gov.vn@other.invalid/media/a.jpg")) {
            assertNull(NewsPhoto.extract("""<meta property="og:image" content="$src">"""))
        }
    }
}
