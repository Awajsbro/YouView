package app.youview

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView

class QueueAdapter(
    private val onPlay: (Int) -> Unit,
    private val onRemove: (Int) -> Unit,
) : RecyclerView.Adapter<QueueAdapter.Holder>() {
    private val items = mutableListOf<QueueItem>()
    var currentIndex: Int = -1

    fun submit(next: List<QueueItem>, current: Int) {
        items.clear()
        items.addAll(next)
        currentIndex = current
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val view = LayoutInflater.from(parent.context).inflate(R.layout.item_queue, parent, false)
        return Holder(view)
    }

    override fun getItemCount(): Int = items.size

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val item = items[position]
        val playing = position == 0
        holder.index.text = if (playing) {
            holder.itemView.context.getString(R.string.queue_now_playing)
        } else {
            (position + 1).toString()
        }
        holder.title.text = item.title.ifBlank { item.videoId }
        holder.title.alpha = if (playing) 1f else 0.85f
        ThumbnailLoader.load(holder.thumb, item.videoId)
        holder.itemView.setOnClickListener { onPlay(holder.bindingAdapterPosition) }
        holder.remove.setOnClickListener { onRemove(holder.bindingAdapterPosition) }
    }

    class Holder(view: View) : RecyclerView.ViewHolder(view) {
        val thumb: ImageView = view.findViewById(R.id.queueThumb)
        val index: TextView = view.findViewById(R.id.queueIndex)
        val title: TextView = view.findViewById(R.id.queueTitle)
        val remove: ImageButton = view.findViewById(R.id.queueRemove)
    }
}
