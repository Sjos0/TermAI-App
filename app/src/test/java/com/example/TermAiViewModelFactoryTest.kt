package com.example

import android.app.Application
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ApplicationProvider
import com.example.viewmodel.TermAiViewModel
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class TermAiViewModelFactoryTest {
    @Test
    fun androidDefaultFactoryCreatesTermAiViewModelWithApplicationOnlyConstructor() {
        val application = ApplicationProvider.getApplicationContext<Application>()
        val factory = ViewModelProvider.AndroidViewModelFactory.getInstance(application)

        val viewModel = factory.create(TermAiViewModel::class.java)

        assertNotNull(viewModel)
        viewModel.onClearedForTest()
    }
}
