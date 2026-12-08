package com.yoshi0311.cooler

import com.yoshi0311.cooler.data.PendingContact
import com.yoshi0311.cooler.data.contactRows
import com.yoshi0311.cooler.data.matchContacts
import com.yoshi0311.cooler.data.parseCsv
import com.yoshi0311.cooler.data.readContactsZip
import com.yoshi0311.cooler.data.net.Person
import com.yoshi0311.cooler.data.net.safeFileName
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class ContactsTest {
    private fun person(name: String, role: String) = Person(name, role, "", "", "?", "부서")

    private fun zip(vararg files: Pair<String, String>): ByteArrayInputStream {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z -> files.forEach { (n, t) -> z.putNextEntry(ZipEntry(n)); z.write(t.toByteArray()); z.closeEntry() } }
        return ByteArrayInputStream(out.toByteArray())
    }

    @Test fun csv_reads_bom_quotes_and_crlf() {
        val rows = parseCsv("﻿teacher_id,name,phone\r\n1,\"홍, 길동\",010-1\r\n2,\"이 \"\"별\"\"\",\r\n")
        assertEquals(listOf(PendingContact("홍, 길동", "010-1")), contactRows(rows))
        assertEquals("이 \"별\"", rows[1]["name"])
    }

    @Test fun zip_prefers_teachers_csv_over_students() {
        val rows = readContactsZip(zip("students.csv" to "name,phone\n학생,010-9\n", "teachers.csv" to "teacher_id,name,phone,pinned\n1,홍길동,010-1,0\n"))
        assertEquals(listOf(PendingContact("홍길동", "010-1")), rows)
    }

    @Test fun same_name_waits_for_me_and_unknown_is_skipped() {
        val people = listOf(person("홍길동", "수학"), person("홍길동", "수학"), person("김민수", "국어"), person("김민수", "체육"), person("이영희", "영어"))
        val m = matchContacts(listOf("홍길동" to "010-1", "김민수" to "010-2", "없는사람" to "010-3", "이영희" to "010-4", "이영희" to "010-5").map { PendingContact(it.first, it.second) }, people)
        assertEquals(mapOf("홍길동|수학" to PendingContact("홍길동", "010-1")), m.attached)      // 같은 사람이 두 묶음에 나온 것은 한 명
        assertEquals(listOf(PendingContact("김민수", "010-2"), PendingContact("이영희", "010-4"), PendingContact("이영희", "010-5")), m.pending)
        assertEquals(1, m.skipped)
    }

    @Test fun file_name_from_pc_is_not_trusted() {
        assertEquals("감독표.hwp", safeFileName("감독표.hwp"))
        assertEquals("b_c.txt", safeFileName("..\\..\\a/b:c.txt"))
        assertEquals("첨부", safeFileName("../"))
    }

    @Test fun ext_and_duty_columns_and_blank_keeps_old() {
        val rows = contactRows(parseCsv("성명,내선,업무분장,phone\n홍길동,213,\"교무기획, 교육과정\",\n빈줄,,,\n"))
        assertEquals(listOf(PendingContact("홍길동", "", "213", "교무기획, 교육과정")), rows)
        assertEquals(PendingContact("홍길동", "010-1", "213", "교무기획, 교육과정"), rows[0].over(PendingContact("홍길동", "010-1", "100", "")))
    }
}
