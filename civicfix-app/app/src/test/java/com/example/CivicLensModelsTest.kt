package com.example

import com.example.models.CivicLensReport
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CivicLensModelsTest {
    @Test fun parsesLiveReportShapeAndInsufficientValues() {
        val json = """{"score":{"value":null,"status":"insufficient_data","formula":"r×25%","components":{"resolution":50.0,"satisfaction":null},"coverage":{"complaints":3,"ratings":1}},"work":{"total":3,"resolved":1,"pending":1,"ongoing":1,"overdue":0,"resolution_percentage":33.3},"efficiency":{"average_resolution_hours":12.0,"median_resolution_hours":12.0,"resolved_within_deadline_percentage":100.0},"quality":{"reopened":0,"repeated_complaints":0,"feedback_count":0,"quality_score":100.0},"satisfaction":{"status":"insufficient_data","ratings_count":1,"minimum_ratings_required":5,"average_rating":4.0,"positive":1,"neutral":0,"negative":0,"locality_survey_status":"insufficient_data","locality_survey_response_count":1,"population_coverage":"Participating users"},"accountability":{"departments":[{"name":"Roads","total":3,"resolved":1,"pending":2,"overdue":0}]},"distribution":{"categories":[]},"trend":{"status":"insufficient_data"},"evidence":[{"complaint_reference":"CFX-1","status":"Pending","has_resolution_evidence":false}]}"""
        val report = Moshi.Builder().addLast(KotlinJsonAdapterFactory()).build().adapter(CivicLensReport::class.java).fromJson(json)!!
        assertNull(report.score.value)
        assertEquals(3, report.work.total)
        assertEquals(1, report.satisfaction.ratingsCount)
        assertEquals("CFX-1", report.evidence.first().complaintReference)
    }
}
