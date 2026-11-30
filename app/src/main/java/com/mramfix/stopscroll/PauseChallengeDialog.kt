package com.mramfix.stopscroll

import android.app.Dialog
import android.os.Bundle
import android.text.InputType
import android.widget.LinearLayout
import android.widget.ScrollView
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.DialogFragment
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import kotlin.random.Random

class PauseChallengeDialog : DialogFragment() {
    private lateinit var terms: IntArray
    private lateinit var inputs: List<TextInputLayout>

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        terms = savedInstanceState?.getIntArray("terms") ?: IntArray(9) { Random.nextInt(10, 100) }
    }

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val context = requireContext()
        val margin = (resources.displayMetrics.density * 24).toInt()
        val form = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(margin, 0, margin, margin / 2)
        }
        val savedAnswers = savedInstanceState?.getStringArray("answers")
        inputs = List(3) { index ->
            val offset = 3 * index
            TextInputLayout(context).apply {
                hint = getString(R.string.challenge_expression, terms[offset], terms[offset + 1], terms[offset + 2])
                addView(TextInputEditText(this.context).apply {
                    inputType = InputType.TYPE_CLASS_NUMBER
                    setSingleLine(true)
                    setText(savedAnswers?.get(index))
                })
                form.addView(this)
            }
        }

        return MaterialAlertDialogBuilder(context)
            .setTitle(R.string.pause)
            .setMessage(R.string.challenge_intro)
            .setView(ScrollView(context).apply { addView(form) })
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.challenge_submit, null)
            .create()
            .apply {
                setOnShowListener {
                    getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener { validateAnswers() }
                }
            }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putIntArray("terms", terms)
        outState.putStringArray("answers", inputs.map { it.editText?.text?.toString().orEmpty() }.toTypedArray())
    }

    private fun validateAnswers() {
        var firstIncorrect: TextInputLayout? = null
        inputs.forEachIndexed { index, input ->
            val offset = index * 3
            val expected = terms[offset] + terms[offset + 1] + terms[offset + 2]
            val correct = input.editText?.text?.toString()?.trim()?.toIntOrNull() == expected
            input.error = if (correct) null else getString(R.string.challenge_wrong)
            if (!correct && firstIncorrect == null) firstIncorrect = input
        }
        val incorrect = firstIncorrect
        if (incorrect != null) {
            incorrect.editText?.requestFocus()
            return
        }
        parentFragmentManager.setFragmentResult(TAG, Bundle.EMPTY)
        dismiss()
    }

    companion object {
        const val TAG = "pause_challenge"
    }
}
