package com.example.viewmodels

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.models.CivicLensReport
import com.example.models.CivicLensRequest
import com.example.models.CivicLensSurveyRequest
import com.example.network.ApiResult
import com.example.repositories.CivicLensRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class CivicLensUiState(val loading:Boolean=false,val report:CivicLensReport?=null,val error:String?=null,val empty:Boolean=false)
class CivicLensViewModel(private val repository:CivicLensRepository=CivicLensRepository()):ViewModel(){
    private val mutableState=MutableStateFlow(CivicLensUiState())
    val state=mutableState.asStateFlow()
    fun analyze(request:CivicLensRequest){
        viewModelScope.launch {
            mutableState.value=CivicLensUiState(loading=true)
            when(val result=repository.analyze(request)){
                is ApiResult.Success -> mutableState.value=CivicLensUiState(report=result.data,empty=result.data.work.total==0)
                is ApiResult.Error -> mutableState.value=CivicLensUiState(error=result.message.ifBlank{"Unable to analyse this area. Check your connection and try again."})
            }
        }
    }
    fun clear(){mutableState.value=CivicLensUiState()}
    fun submitSurvey(request:CivicLensSurveyRequest){viewModelScope.launch{when(val result=repository.submitSurvey(request)){is ApiResult.Success->mutableState.value=mutableState.value.copy(error="Your locality feedback was recorded. Results represent participating CivicFix users.");is ApiResult.Error->mutableState.value=mutableState.value.copy(error=result.message.ifBlank{"Unable to submit feedback."})}}}
}
