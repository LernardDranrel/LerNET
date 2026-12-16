package app.lernet.desktop

import java.awt.EventQueue
import java.lang.reflect.InvocationTargetException
import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runners.model.Statement

/** The scene, popup owners and their drawing callbacks share the Compose Desktop UI thread. */
internal class SceneThreadRule : TestRule {
    override fun apply(base: Statement, description: Description): Statement = object : Statement() {
        override fun evaluate() {
            if (EventQueue.isDispatchThread()) return base.evaluate()
            try {
                EventQueue.invokeAndWait { base.evaluate() }
            } catch (failure: InvocationTargetException) {
                throw failure.cause ?: failure
            }
        }
    }
}
