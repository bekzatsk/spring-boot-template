package kz.innlab.consumer

import com.google.firebase.FirebaseApp
import org.mockito.Mockito.mock
import org.springframework.boot.test.context.runner.WebApplicationContextRunner

/**
 * Firebase beans need a `FirebaseApp`, and the starter's own builds one from
 * FIREBASE_CREDENTIALS_JSON in the environment. Supplying it here is what lets a test reach
 * `FirebasePushService` — and it works only because `FirebaseConfig.firebaseApp` is
 * `@ConditionalOnMissingBean`.
 *
 * Lives in the notification module, not in the core's shared `ConsumerContext.kt`: the core has no
 * Firebase on its classpath.
 */
fun WebApplicationContextRunner.withStubFirebaseApp(): WebApplicationContextRunner =
    withBean(FirebaseApp::class.java, { mock(FirebaseApp::class.java) })
