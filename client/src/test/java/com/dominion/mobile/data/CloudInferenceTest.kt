package com.dominion.mobile.data
import com.dominion.mobile.data.remote.*
import org.junit.Assert.*
import org.junit.Test
import okhttp3.ResponseBody.Companion.toResponseBody
class CloudInferenceTest {
 @Test fun aiServiceFailuresDoNotTellSignedInUsersToReconnectGoogle(){
  fun message(code:Int)=inferenceFailureMessage(retrofit2.HttpException(retrofit2.Response.error<Any>(code,"{}".toResponseBody())))
  assertTrue(message(401).contains("로그인"))
  assertTrue(message(429).contains("한도"))
  for(code in listOf(502,503,504)){
   assertTrue(message(code).contains("AI 응답 서비스"))
   assertFalse(message(code).contains("Google"))
   assertFalse(message(code).contains("로그인"))
  }
  assertTrue(inferenceFailureMessage(java.io.IOException()).contains("네트워크"))
 }
 @Test fun responseMustBeRealAndMatchRequestedModel(){
  val answer=CloudCompletionResponse("id","@cf/model",listOf(CloudCompletionChoice(CloudChatMessage("assistant","ok"))))
  assertEquals("ok",answer.verified("@cf/model").content)
  assertEquals("@cf/model",answer.verified("dominion/free-auto").model)
  assertTrue(runCatching{answer.verified("other")}.isFailure)
  assertTrue(runCatching{answer.copy(choices=emptyList()).verified("@cf/model")}.isFailure)
 }
 @Test fun completionImagesAcceptOnlyBoundedImageDataUrls(){
  val base=listOf(CloudChatMessage("user","이 스크린샷 설명해줘"))
  val ok=CloudCompletionRequest("dominion/free-auto",base,images=listOf("data:image/jpeg;base64,aGVsbG8="))
  ok.validated()
  assertTrue(runCatching{ok.copy(images=emptyList()).validated()}.isFailure)
  assertTrue(runCatching{ok.copy(images=listOf("https://example.com/a.png")).validated()}.isFailure)
  assertTrue(runCatching{ok.copy(images=listOf("data:image/svg+xml;base64,PHN2Zz4=")).validated()}.isFailure)
  assertTrue(runCatching{ok.copy(images=List(5){"data:image/png;base64,aGVsbG8="}).validated()}.isFailure)
  assertTrue(inferenceFailureMessage(com.dominion.mobile.data.remote.engine.EngineRequestException(502,"vision_unavailable")).contains("이미지 인식"))
  assertTrue(inferenceFailureMessage(com.dominion.mobile.data.remote.engine.EngineRequestException(502,"model_unavailable")).contains("모델"))
  assertTrue(inferenceFailureMessage(com.dominion.mobile.data.remote.engine.EngineRequestException(502,"approval_required")).contains("승인"))
 }
 @Test fun completionIdentityIsBoundedMarkdown(){
  val base=listOf(CloudChatMessage("user","hi"))
  CloudCompletionRequest("dominion/free-auto",base,identity="# SOUL\n존댓말").validated()
  assertTrue(runCatching{CloudCompletionRequest("dominion/free-auto",base,identity="x".repeat(4001)).validated()}.isFailure)
  assertTrue(runCatching{CloudCompletionRequest("dominion/free-auto",base,identity="   ").validated()}.isFailure)
 }
}
