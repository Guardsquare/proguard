package proguard.optimize

import io.kotest.assertions.throwables.shouldNotThrowAny
import io.kotest.core.spec.style.BehaviorSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import proguard.AppView
import proguard.classfile.AccessConstants
import proguard.classfile.util.ClassPoolClassLoader
import proguard.classfile.visitor.ClassCleaner
import proguard.mark.Marker
import proguard.testutils.ClassPoolBuilder
import proguard.testutils.KotlinSource
import testutils.asConfiguration

class SyntheticClassSpecializationTest : BehaviorSpec({

    Given("A multi-file class part with a method that casts its return value to a more general type") {
        val (programClassPool, libraryClassPool) =
            ClassPoolBuilder.fromSource(
                KotlinSource(
                    "Paragraphs.kt",
                    """
                    @file:JvmMultifileClass
                    @file:JvmName("Paragraphs")

                    interface Paragraph
                    class ParagraphImpl(val text: String) : Paragraph

                    fun createParagraph(text: String): Paragraph = ParagraphImpl(text) as Paragraph
                    """.trimIndent(),
                ),
                KotlinSource(
                    "Main.kt",
                    """
                    object Main {
                        @JvmStatic
                        fun run(text: String): String = createParagraph(text).toString()
                    }
                    """.trimIndent(),
                ),
                initialize = false,
            )

        // Without -keepkotlinmetadata, the Kotlin metadata is not initialized,
        // so the methods of the facade and its parts are not linked.
        ClassPoolBuilder.initialize(programClassPool, containsKotlinCode = false)

        val part = programClassPool.getClass("Paragraphs__ParagraphsKt")
        part shouldNotBe null
        (part.accessFlags and AccessConstants.SYNTHETIC) shouldNotBe 0

        When("Optimizing with return type specialization") {
            val configuration =
                """
                -keep class Main { *; }
                -optimizations method/specialization/returntype
                """.asConfiguration()
            val appView = AppView(programClassPool, libraryClassPool)
            programClassPool.classesAccept(ClassCleaner())
            Marker(configuration).execute(appView)
            Optimizer(configuration).execute(appView)

            Then("The return type should match the type of the cast") {
                part.findMethod("createParagraph", "(Ljava/lang/String;)LParagraph;") shouldNotBe null
            }

            Then("The optimized code should pass the verifier") {
                shouldNotThrowAny {
                    val main = ClassPoolClassLoader(programClassPool).loadClass("Main")
                    val result = main.getMethod("run", String::class.java).invoke(null, "text") as String
                    result.startsWith("ParagraphImpl@") shouldBe true
                }
            }
        }
    }
})
