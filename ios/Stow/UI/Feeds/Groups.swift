import StowKit
import SwiftUI

/// Settings › Channel groups: every group, to open, reorder or add.
struct GroupsScreen: View {
    @Environment(Repository.self) private var repository
    @Environment(Shell.self) private var shell
    @Environment(\.stowColors) private var colors
    @Environment(\.dynamicTypeSize) private var typeSize
    @State private var creating = false

    var body: some View {
        let groups = repository.groups
        List {
            Section {
                ForEach(groups) { group in
                    NavigationLink(value: Route.group(group.id)) {
                        // The count on the right, the name shortened to make room for it. At the
                        // accessibility sizes that leaves the name a few letters: there the count
                        // goes under it and the name gets the row's width, on up to two lines.
                        if typeSize.isAccessibilitySize {
                            VStack(alignment: .leading, spacing: 2) {
                                Text(group.name).lineLimit(2)
                                Text(Format.count(group.channels.count, "channel"))
                                    .font(.subheadline)
                                    .foregroundStyle(colors.secondaryText)
                            }
                        } else {
                            HStack(spacing: 8) {
                                Text(group.name).lineLimit(1)
                                Spacer(minLength: 0)
                                Text(Format.count(group.channels.count, "channel"))
                                    .foregroundStyle(colors.secondaryText)
                                    .fixedSize()
                            }
                        }
                    }
                }
                .onMove { from, to in
                    guard let index = from.first else { return }
                    let target = to > index ? to - 1 : to
                    if target != index { shell.groupActions.move(groups[index].id, by: target - index) }
                }
                .listRowBackground(colors.raised)
            } header: {
                if !groups.isEmpty {
                    Text(tr("Pick a group on Home to see only its channels, newest first."))
                        .textCase(nil)
                }
            }
        }
        .scrollContentBackground(.hidden)
        .background(colors.groupedBackground)
        .overlay {
            if groups.isEmpty { EmptyState(tr("No groups yet. Tap + to make one, or use “Add channel to a group” on any video.")) }
        }
        .navigationTitle(tr("Channel groups"))
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            if groups.count > 1 { EditButton() }
            Button(tr("New group"), systemImage: "plus") { creating = true }
        }
        .nameAlert(tr("New group"), isPresented: $creating, confirm: tr("Create")) { name in
            let group = shell.groupActions.create(name)
            shell.open(.group(group.id))
        }
    }
}

/// One group: rename it, its channels (remove, add from any channel Stow knows), delete it.
struct GroupScreen: View {
    let groupId: String
    @Environment(Repository.self) private var repository
    @Environment(Shell.self) private var shell
    @Environment(\.stowColors) private var colors
    @State private var renaming = false
    @State private var adding = false
    @State private var deleting = false

    var body: some View {
        if let group = repository.groups.first(where: { $0.id == groupId }) {
            content(group)
        } else {
            EmptyState(tr("This group was deleted."))
                .frame(maxWidth: .infinity, maxHeight: .infinity)
                .background(colors.groupedBackground)
                .navigationTitle(tr("Group"))
                .navigationBarTitleDisplayMode(.inline)
        }
    }

    private func content(_ group: ChannelGroup) -> some View {
        let avatars = repository.avatars
        let actions = shell.groupActions
        return List {
            Section {
                ForEach(group.channels) { channel in
                    HStack(spacing: 12) {
                        ChannelAvatar(url: avatars[channel.id], name: channel.title, size: 32)
                        Text(channel.title).lineLimit(1)
                        Spacer()
                        Button {
                            actions.set(group.id, channel: channel, included: false)
                        } label: {
                            Image(systemName: "minus.circle.fill")
                                .font(.title3)
                                .foregroundStyle(colors.destructive)
                        }
                        .buttonStyle(.borderless)
                        .accessibilityLabel(tr("Remove %@", channel.title))
                    }
                    .swipeActions {
                        Button(tr("Remove"), role: .destructive) { actions.set(group.id, channel: channel, included: false) }
                    }
                }
                Button {
                    adding = true
                } label: {
                    Label(tr("Add channels"), systemImage: "plus")
                }
            } header: {
                Text(tr("Channels"))
            } footer: {
                Text(tr("Any video's ⋯ menu can add its channel too. Channels you don't follow yet get followed."))
            }
            .listRowBackground(colors.raised)
            Section {
                Button(tr("Delete group"), role: .destructive) { deleting = true }
                    .foregroundStyle(colors.destructive)
            }
            .listRowBackground(colors.raised)
        }
        // A channel taken out with its minus button folds away like a swiped one.
        .animation(Motion.standard, value: group.channels.map(\.id))
        .scrollContentBackground(.hidden)
        .background(colors.groupedBackground)
        .navigationTitle(group.name)
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            Button(tr("Rename")) { renaming = true }
        }
        .nameAlert(tr("Rename group"), isPresented: $renaming, initial: group.name) { actions.rename(group.id, to: $0) }
        .sheet(isPresented: $adding) {
            AddChannelsSheet(groupId: group.id).sheetTheme(repository)
        }
        .confirmationDialog(tr("Delete “%@”?", group.name), isPresented: $deleting, titleVisibility: .visible) {
            Button(tr("Delete"), role: .destructive) {
                actions.delete(group.id)
                shell.back()
            }
        } message: {
            Text(tr("The channels stay; only the group goes."))
        }
    }
}

/// Every channel Stow knows, ticked when it's in the group.
private struct AddChannelsSheet: View {
    let groupId: String
    @Environment(Repository.self) private var repository
    @Environment(Shell.self) private var shell
    @Environment(\.stowColors) private var colors
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        let group = repository.groups.first { $0.id == groupId }
        let included = group?.channelIds ?? []
        let known = repository.knownChannels
        NavigationStack {
            List(known) { channel in
                let isIn = included.contains(channel.id)
                Button {
                    if shell.groupActions.set(groupId, channel: GroupChannel(id: channel.id, title: channel.title), included: !isIn) {
                        shell.notify(tr("Following %@ too", channel.title))
                    }
                } label: {
                    HStack(spacing: 12) {
                        ChannelAvatar(url: channel.avatarURL ?? repository.avatars[channel.id], name: channel.title, size: 32)
                        Text(channel.title).foregroundStyle(colors.text).lineLimit(1)
                        Spacer()
                        Image(systemName: isIn ? "checkmark.circle.fill" : "circle")
                            .font(.title3)
                            .foregroundStyle(isIn ? colors.accent : colors.secondaryText)
                    }
                }
                .accessibilityAddTraits(isIn ? .isSelected : [])
                .listRowBackground(colors.raised)
            }
            .scrollContentBackground(.hidden)
            .background(colors.groupedBackground)
            .overlay {
                if known.isEmpty {
                    EmptyState(tr("No channels yet: follow some, or sign in to YouTube for your feeds."))
                }
            }
            .navigationTitle(tr("Add to %@", group?.name ?? tr("group")))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) { Button(tr("Done")) { dismiss() } }
            }
        }
    }
}

/// "Add channel to a group": a tick per group, and a new group with this channel in it.
struct GroupPickerSheet: View {
    let channel: GroupChannel
    @Environment(Repository.self) private var repository
    @Environment(Shell.self) private var shell
    @Environment(\.stowColors) private var colors
    @Environment(\.dismiss) private var dismiss
    @State private var creating = false

    var body: some View {
        let actions = shell.groupActions
        NavigationStack {
            List {
                Section {
                    ForEach(repository.groups) { group in
                        let isIn = group.channelIds.contains(channel.id)
                        Button {
                            let followed = actions.set(group.id, channel: channel, included: !isIn)
                            shell.notify(isIn ? tr("Removed from %@", group.name)
                                         : followed ? tr("Added to %@. Following %@ too", group.name, channel.title) : tr("Added to %@", group.name))
                        } label: {
                            HStack {
                                Image(systemName: isIn ? "checkmark.circle.fill" : "circle")
                                    .font(.title3)
                                    .foregroundStyle(isIn ? colors.accent : colors.secondaryText)
                                Text(group.name).foregroundStyle(colors.text).lineLimit(1)
                                Spacer()
                                Text(Format.count(group.channels.count, "channel"))
                                    .font(.footnote)
                                    .foregroundStyle(colors.secondaryText)
                            }
                        }
                        .accessibilityAddTraits(isIn ? .isSelected : [])
                    }
                    Button {
                        creating = true
                    } label: {
                        Label(tr("New group"), systemImage: "plus")
                    }
                } footer: {
                    Text(tr("Home can show just a group's channels. Stow follows any channel it doesn't follow yet."))
                }
                .listRowBackground(colors.raised)
            }
            .scrollContentBackground(.hidden)
            .background(colors.groupedBackground)
            .navigationTitle(tr("Add %@ to…", channel.title))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) { Button(tr("Done")) { dismiss() } }
            }
            .nameAlert(tr("New group"), isPresented: $creating, confirm: tr("Create")) { name in
                let followedBefore = repository.followedIds.contains(channel.id)
                actions.create(name, with: channel)
                // Otherwise create's own toast says it's followed too.
                if followedBefore { shell.notify(tr("Added to %@", name)) }
            }
        }
        .presentationDetents([.medium, .large])
    }
}
