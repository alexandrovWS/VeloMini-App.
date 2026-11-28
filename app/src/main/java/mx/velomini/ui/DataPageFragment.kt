package mx.velomini.ui

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.launch
import mx.velomini.data.AppPrefs
import mx.velomini.data.Metric
import mx.velomini.data.MetricFormat
import mx.velomini.ride.RideEngine

/** Pantalla de datos configurable. Mantén presionado un campo para cambiarlo. */
class DataPageFragment : Fragment() {
    private val index get() = requireArguments().getInt(ARG_INDEX)
    private lateinit var root: LinearLayout
    private var fields: List<Pair<Metric, FieldView>> = emptyList()

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        root = LinearLayout(requireContext()).apply { orientation = LinearLayout.VERTICAL }
        build()
        return root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        viewLifecycleOwner.lifecycleScope.launch {
            // Solo la pantalla visible (RESUMED) se redibuja: ahorra CPU y batería
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                RideEngine.metrics.collect { m ->
                    for ((metric, v) in fields) v.setValue(MetricFormat.value(metric, m), MetricFormat.color(metric, m))
                }
            }
        }
    }

    private fun build() {
        root.removeAllViews()
        val metrics = AppPrefs.pages.getOrNull(index) ?: return
        val gap = (2 * resources.displayMetrics.density).toInt()
        val out = ArrayList<Pair<Metric, FieldView>>()
        var i = 0
        for (rowSize in rowsFor(metrics.size)) {
            val row = LinearLayout(requireContext()).apply { orientation = LinearLayout.HORIZONTAL }
            val weight = if (rowSize == 1 && metrics.size > 3) 1.25f else 1f
            root.addView(row, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, weight))
            repeat(rowSize) {
                val pos = i++
                val metric = metrics[pos]
                val fv = FieldView(requireContext())
                fv.setMetric(metric)
                fv.setOnLongClickListener { pickMetric(pos); true }
                row.addView(fv, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f).apply {
                    setMargins(gap, gap, gap, gap)
                })
                out.add(metric to fv)
            }
        }
        fields = out
        val m = RideEngine.metrics.value
        for ((metric, v) in fields) v.setValue(MetricFormat.value(metric, m), MetricFormat.color(metric, m))
    }

    private fun pickMetric(pos: Int) {
        val all = Metric.values()
        AlertDialog.Builder(requireContext())
            .setTitle("Campo ${pos + 1}")
            .setItems(all.map { if (it.unit.isEmpty()) it.label else "${it.label} (${it.unit})" }.toTypedArray()) { _, which ->
                val pages = AppPrefs.pages.map { it.toMutableList() }.toMutableList()
                if (index < pages.size && pos < pages[index].size) {
                    pages[index][pos] = all[which]
                    AppPrefs.pages = pages
                    build()
                }
            }
            .show()
    }

    companion object {
        private const val ARG_INDEX = "index"

        fun newInstance(index: Int) = DataPageFragment().apply {
            arguments = Bundle().apply { putInt(ARG_INDEX, index) }
        }

        /** 1-3 campos: una columna. Más: el primero grande si es impar, el resto en pares. */
        fun rowsFor(n: Int): List<Int> = when {
            n <= 3 -> List(n) { 1 }
            n % 2 == 1 -> listOf(1) + List(n / 2) { 2 }
            else -> List(n / 2) { 2 }
        }
    }
}
