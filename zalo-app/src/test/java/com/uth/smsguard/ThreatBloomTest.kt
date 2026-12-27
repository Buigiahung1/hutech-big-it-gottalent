package com.uth.smsguard

import org.junit.Assert.*
import org.junit.Test

class ThreatBloomTest {
    @Test fun pythonKeysAreCompatibleAndScoped() {
        // Independently emitted by scripts/threat_sync.py: positions() for two test keys.
        val data=ByteArray(499200)
        for (i in intArrayOf(348004,1800347,3252690,711433,2163776,3616119,1074862,
            3303368,1669327,35286,2394845,760804,3120363,1486322)) {
            data[i/8]=(data[i/8].toInt() or (1 shl (i%8))).toByte()
        }
        val db=ThreatBloom.decode(data)
        assertTrue(db.lookup("A.Example.","/path"))
        assertFalse(db.lookup("not.a.example","/"))
        assertTrue(db.lookup("bit.ly","/CaseAbC?foo=2"))
        assertFalse(db.lookup("bit.ly","/CaseABC?foo=2"))
        assertFalse(db.lookup("bit.ly","/"))
        assertFalse(db.lookup("bit.ly",""))
    }
    @Test fun invalidSizeOrSaturationIsRejected(){
        for(data in listOf(ByteArray(0),ByteArray(499199),ByteArray(499200),ByteArray(499200){-1})) {
            assertThrows(IllegalArgumentException::class.java){ ThreatBloom.decode(data) }
        }
    }
    @Test fun noUpdateOnCorruptionOrRollback(){
        val bytes=ByteArray(ThreatBloom.SIZE){0x55.toByte()}
        val checksum=ThreatBloom.digest(bytes)
        val valid=ThreatBloom.checked(bytes.copyOf(),checksum,400000)
        assertNotNull(valid)
        bytes[300]=0
        assertThrows(IllegalArgumentException::class.java){ThreatBloom.checked(bytes,checksum,400000)}
        assertThrows(IllegalArgumentException::class.java){
            ThreatBloom.checked(bytes,ThreatBloom.digest(bytes),50000)
        }
        assertFalse(ThreatBloom.canInstall(199,200,199,201))
        assertFalse(ThreatBloom.canInstall(200,200,199,201))
        assertFalse(ThreatBloom.canInstall(201,200,202,201))
        assertFalse(ThreatBloom.canInstall(999999,200,202,201))
        assertTrue(ThreatBloom.canInstall(202,200,202,201))
    }
}
