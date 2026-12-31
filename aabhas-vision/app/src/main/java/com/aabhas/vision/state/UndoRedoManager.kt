package com.aabhas.vision.state

import java.util.ArrayDeque

import com.aabhas.vision.model.EditorProject

class UndoRedoManager(private val maxSteps: Int = 30) {
    private val undoStack = ArrayDeque<EditorProject>()
    private val redoStack = ArrayDeque<EditorProject>()

    fun record(current: EditorProject) {
        undoStack.addLast(current.copy(clips = current.clips.toList()))
        if (undoStack.size > maxSteps) {
            undoStack.removeFirst()
        }
        redoStack.clear()
    }

    fun clear() {
        undoStack.clear()
        redoStack.clear()
    }

    fun canUndo(): Boolean = undoStack.isNotEmpty()
    fun canRedo(): Boolean = redoStack.isNotEmpty()

    fun undo(current: EditorProject): EditorProject? {
        if (undoStack.isEmpty()) return null
        redoStack.addLast(current.copy(clips = current.clips.toList()))
        return undoStack.removeLast()
    }

    fun redo(current: EditorProject): EditorProject? {
        if (redoStack.isEmpty()) return null
        undoStack.addLast(current.copy(clips = current.clips.toList()))
        return redoStack.removeLast()
    }
}
