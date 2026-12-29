package io.github.quickflow.ui

import android.os.Bundle
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.fragment.app.Fragment
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.bottomnavigation.BottomNavigationView
import io.github.quickflow.R

class MainActivity : AppCompatActivity() {

    companion object {
        private const val TAG_OVERVIEW = "tab_overview"
        private const val TAG_GESTURE = "tab_gesture"
        private const val TAG_WINDOW = "tab_window"
        private const val TAG_TOOLS = "tab_tools"
        private const val KEY_SELECTED_TAB = "selected_tab"
    }

    private lateinit var bottomNav: BottomNavigationView
    private var currentTag: String = TAG_OVERVIEW

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        val toolbar = findViewById<MaterialToolbar>(R.id.topAppBar)
        bottomNav = findViewById(R.id.bottomNav)

        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.rootCoordinator)) { _, insets ->
            val sysBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            toolbar.setPadding(toolbar.paddingLeft, sysBars.top, toolbar.paddingRight, toolbar.paddingBottom)
            bottomNav.setPadding(bottomNav.paddingLeft, bottomNav.paddingTop, bottomNav.paddingRight, sysBars.bottom)
            insets
        }

        val initialTab = savedInstanceState?.getInt(KEY_SELECTED_TAB, R.id.tab_overview) ?: R.id.tab_overview
        bottomNav.setOnItemSelectedListener { item ->
            showTab(item.itemId)
            true
        }
        bottomNav.selectedItemId = initialTab
    }

    override fun onResume() {
        super.onResume()
        ServiceBridge.refreshConnectionState()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(KEY_SELECTED_TAB, bottomNav.selectedItemId)
    }

    fun navigateToTab(menuItemId: Int) {
        if (::bottomNav.isInitialized && bottomNav.selectedItemId != menuItemId) {
            bottomNav.selectedItemId = menuItemId
        }
    }

    private fun showTab(menuItemId: Int) {
        val targetTag = when (menuItemId) {
            R.id.tab_gesture -> TAG_GESTURE
            R.id.tab_window_zen -> TAG_WINDOW
            R.id.tab_tools -> TAG_TOOLS
            else -> TAG_OVERVIEW
        }

        val fm = supportFragmentManager
        val tx = fm.beginTransaction()

        val existingCurrent = fm.findFragmentByTag(currentTag)
        if (existingCurrent != null && currentTag != targetTag) {
            tx.hide(existingCurrent)
        }

        var target = fm.findFragmentByTag(targetTag)
        if (target == null) {
            target = createFragment(targetTag)
            tx.add(R.id.fragmentContainer, target, targetTag)
        } else {
            tx.show(target)
        }

        tx.commit()
        currentTag = targetTag
    }

    private fun createFragment(tag: String): Fragment = when (tag) {
        TAG_GESTURE -> GestureFragment()
        TAG_WINDOW -> WindowZenFragment()
        TAG_TOOLS -> ToolsFragment()
        else -> OverviewFragment()
    }
}
