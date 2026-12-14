package blinky.internal

private[internal] object MutationDiff {
  private val ContextLines = 3

  // Each mutant replaces one contiguous span. Build its hunk directly from the
  // affected lines and their context, without diffing the whole file.
  def render(source: String, start: Int, end: Int, replacement: String): String = {
    if (source.substring(start, end) == replacement) ""
    else {
      val firstLine = source.lastIndexOf('\n', start - 1) + 1
      val nextNewline = source.indexOf('\n', end)
      val lastLineEnd = if (nextNewline < 0) source.length else nextNewline + 1
      val contextStart = (1 to ContextLines).foldLeft(firstLine) { (offset, _) =>
        source.lastIndexOf('\n', offset - 2) + 1
      }
      val contextEnd = (1 to ContextLines).foldLeft(lastLineEnd) { (offset, _) =>
        val newline = source.indexOf('\n', offset)
        if (newline < 0) source.length else newline + 1
      }
      val leading = source.substring(contextStart, firstLine)
      val removed = source.substring(firstLine, lastLineEnd)
      val added =
        source.substring(firstLine, start) + replacement + source.substring(end, lastLineEnd)
      val trailing = source.substring(lastLineEnd, contextEnd)
      val startLine = source.iterator.take(contextStart).count(_ == '\n') + 1
      def lineCount(text: String): Int =
        text.count(_ == '\n') + (if (text.nonEmpty && !text.endsWith("\n")) 1 else 0)
      val contextSize = lineCount(leading) + lineCount(trailing)
      val oldSize = contextSize + lineCount(removed)
      val newSize = contextSize + lineCount(added)
      def atSize(size: Int): Int = if (size == 0) startLine - 1 else startLine
      val header = s"@@ -${atSize(oldSize)},$oldSize +${atSize(newSize)},$newSize @@"
      val result = new StringBuilder(header)
      def appendLines(text: String, prefix: Char): Unit = {
        val lines = text.split("\n", -1)
        lines.iterator.take(lineCount(text)).foreach { line =>
          result.append('\n').append(prefix).append(line)
        }
        if (text.nonEmpty && !text.endsWith("\n")) {
          result.append("\n\\ No newline at end of file")
          ()
        }
      }
      appendLines(leading, ' ')
      appendLines(removed, '-')
      appendLines(added, '+')
      appendLines(trailing, ' ')
      result.toString
    }
  }
}
