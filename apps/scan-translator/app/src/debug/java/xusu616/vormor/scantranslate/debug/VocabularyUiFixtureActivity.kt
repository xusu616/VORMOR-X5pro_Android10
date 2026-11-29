package xusu616.vormor.scantranslate.debug

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import java.io.File
import xusu616.vormor.scantranslate.VocabularyImportActivity

/** This fixture can only write to the explicitly separate validation application's storage. */
class VocabularyUiFixtureActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        check(packageName == "xusu616.vormor.scantranslate.validation")
        val directory = File(filesDir, "vocabulary-packs/20261129")
        check(directory.mkdirs()) { "The validation fixture must use a new directory" }
        val file = File(directory, "validation-sample.json")
        check(file.createNewFile())
        file.writeText("""
            {"title":"隔离界面测试","words":[
              {"word":"apple","meaning":"苹果","questions":[{
                "prompt":"apple 的中文意思是什么？",
                "choices":["香蕉","苹果","书","水"],"answerIndex":1,
                "explanation":"apple 表示苹果。"
              }]},
              {"word":"book","meaning":"书","questions":[{
                "prompt":"Which word means 书?",
                "choices":["book","apple","water","banana"],"answerIndex":0,
                "explanation":"book 在这里表示书。"
              }]}
            ]}
        """.trimIndent())
        startActivity(Intent(this, VocabularyImportActivity::class.java))
        finish()
    }
}
