package app.youview

import android.annotation.SuppressLint
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.RecyclerView

class QueueAdapter(
    private val onPlay: (Int) -> Unit,
    private val onRemove: (Int) -> Unit,
    private val onStartDrag: (Holder) -> Unit,
) : RecyclerView.Adapter<QueueAdapter.Holder>() {
    private val items = mutableListOf<QueueItem>()
    var currentIndex: Int = -1
        private set

    init {
        setHasStableIds(true)
    }

    fun snapshot(): List<QueueItem> = items.toList()

    fun submit(next: List<QueueItem>, current: Int) {
        val old = items.toList()
        val diff = DiffUtil.calculateDiff(object : DiffUtil.Callback() {
            override fun getOldListSize(): Int = old.size
            override fun getNewListSize(): Int = next.size
            override fun areItemsTheSame(oldItemPosition: Int, newItemPosition: Int): Boolean =
                old[oldItemPosition].videoId == next[newItemPosition].videoId
            override fun areContentsTheSame(oldItemPosition: Int, newItemPosition: Int): Boolean {
                val a = old[oldItemPosition]
                val b = next[newItemPosition]
                // Index labels ("En cours", 2, 3…) depend on absolute position.
                // After auto-advance, items shift up but DiffUtil would otherwise
                // skip rebinds and leave stale numbers (En cours, 3, 4…).
                return a == b && oldItemPosition == newItemPosition
            }
        })
        items.clear()
        items.addAll(next)
        currentIndex = current
        diff.dispatchUpdatesTo(this)
        // Ensure every visible row refreshes its index label after structural moves.
        if (items.isNotEmpty()) {
            notifyItemRangeChanged(0, items.size, PAYLOAD_INDEX)
        }
    }

    /** In-drag reorder without a full list refresh. */
    fun moveItem(from: Int, to: Int) {
        if (from !in items.indices || to !in items.indices || from == to) return
        val item = items.removeAt(from)
        items.add(to, item)
        notifyItemMoved(from, to)
        // Refresh index labels for affected rows.
        val start = minOf(from, to)
        val count = kotlin.math.abs(from - to) + 1
        notifyItemRangeChanged(start, count, PAYLOAD_INDEX)
    }

    override fun getItemId(position: Int): Long =
        items.getOrNull(position)?.videoId?.hashCode()?.toLong() ?: RecyclerView.NO_ID

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val view = LayoutInflater.from(parent.context).inflate(R.layout.item_queue, parent, false)
        return Holder(view)
    }

    override fun getItemCount(): Int = items.size

    @SuppressLint("ClickableViewAccessibility")
    override fun onBindViewHolder(holder: Holder, position: Int, payloads: MutableList<Any>) {
        if (payloads.contains(PAYLOAD_INDEX)) {
            bindIndex(holder, position)
            return
        }
        super.onBindViewHolder(holder, position, payloads)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onBindViewHolder(holder: Holder, position: Int) {
        val item = items[position]
        val playing = position == 0
        bindIndex(holder, position)
        holder.title.text = item.title.ifBlank { item.videoId }
        holder.title.alpha = if (playing) 1f else 0.85f
        ThumbnailLoader.load(holder.thumb, item.videoId)
        holder.dragHandle.visibility = if (playing) View.INVISIBLE else View.VISIBLE
        holder.dragHandle.alpha = if (playing) 0f else 1f
        holder.itemView.setOnClickListener {
            val pos = holder.bindingAdapterPosition
            if (pos != RecyclerView.NO_POSITION) onPlay(pos)
        }
        holder.remove.setOnClickListener {
            val pos = holder.bindingAdapterPosition
            if (pos != RecyclerView.NO_POSITION) onRemove(pos)
        }
        holder.dragHandle.setOnTouchListener { _, event ->
            if (playing) return@setOnTouchListener false
            if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                onStartDrag(holder)
                true
            } else {
                false
            }
        }
    }

    private fun bindIndex(holder: Holder, position: Int) {
        holder.index.text = if (position == 0) {
            holder.itemView.context.getString(R.string.queue_now_playing)
        } else {
            (position + 1).toString()
        }
    }

    class Holder(view: View) : RecyclerView.ViewHolder(view) {
        val dragHandle: ImageView = view.findViewById(R.id.queueDragHandle)
        val thumb: ImageView = view.findViewById(R.id.queueThumb)
        val index: TextView = view.findViewById(R.id.queueIndex)
        val title: TextView = view.findViewById(R.id.queueTitle)
        val remove: ImageButton = view.findViewById(R.id.queueRemove)
    }

    companion object {
        private const val PAYLOAD_INDEX = "index"
    }
}
